package de.norm.events.scraper.loge

import de.norm.events.scraper.EventSource
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.UNRESOLVED_EVENT_DATE
import de.norm.events.scraper.extractEventSlug
import de.norm.events.scraper.jsonLdEvents
import de.norm.events.scraper.schemaDate
import de.norm.events.scraper.schemaImageUrl
import de.norm.events.scraper.schemaName
import de.norm.events.scraper.schemaStatus
import de.norm.events.scraper.schemaTime
import de.norm.events.scraper.stringOrNull
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import tools.jackson.databind.JsonNode
import java.math.BigDecimal

/**
 * Pure parser for Loge event detail pages (`/event-details/<slug>`).
 *
 * Each page carries a `<script type="application/ld+json">` schema.org `Event` block — the most
 * stable source on the page (ADR-007 §"Selector Strategy" priority 1). **Primary** for the
 * ticket price and the ticket link (`offers`, whose `url` is the event page with its Wix checkout, #6312);
 * confirms title, Berlin-local date/start time (from the offset-aware `startDate`) and status. The About
 * section's paragraphs are the description, the bill with each act's genre and city (#5103). No artist roster is
 * rendered, so `artists` are left to the overview
 * via [LogeWebsiteImporter.fillGapsFromOverview].
 *
 * The description stays plain on purpose (#6023): its only bold is each act's name in the bill (`**MOMMY BOYS** (PostPunk /
 * Berlin)`), which is layout.
 *
 * @see LogeOverviewPageScraper for overview parsing (discovery, artists, fallback).
 * @see LogeWebsiteImporter for the HTTP fetch orchestrator.
 * @see <a href="https://www.loge-berlin.org/event-details/estamoe-daloy-furie">Example detail page</a>
 */
class LogeDetailPageScraper {
    private val logger = KotlinLogging.logger {}

    /**
     * Parses a detail page into a [ScrapedEvent], or `null` without parseable schema.org `Event`
     * JSON-LD or a title.
     *
     * @param sourceUrl the event's URL: [ScrapedEvent.sourceUrl] and the [ScrapedEvent.sourceId].
     */
    fun scrape(
        document: Document,
        sourceUrl: String
    ): ScrapedEvent? {
        val event = document.jsonLdEvents().firstOrNull()
        if (event == null) {
            logger.warn { "Detail page has no schema.org Event JSON-LD, skipping" }
            return null
        }
        val title = event.schemaName()
        if (title == null) {
            logger.warn { "Detail page has no event name, skipping" }
            return null
        }

        return ScrapedEvent(
            title = title,
            // Detail pages always carry the real date; sentinel only if absent (then fillGapsFromOverview).
            eventDate = event.schemaDate("startDate") ?: UNRESOLVED_EVENT_DATE,
            startTime = event.schemaTime("startDate"),
            imageUrl = event.schemaImageUrl(),
            sourceUrl = sourceUrl,
            sourceId = "${EventSource.LOGE.sourceIdPrefix}${extractEventSlug(sourceUrl, "/event-details/")}",
            pricePresale = parsePresalePrice(event.path("offers")),
            ticketUrl = event.path("offers").stringOrNull("url")?.takeIf { it.startsWith("https://") },
            status = event.schemaStatus(),
            description = aboutText(document)
        )
    }

    /** The About section's paragraphs, one per line, or `null` for a page without one. The heading is an `h2`, so `p` skips it. */
    private fun aboutText(document: Document): String? =
        document
            .select("[data-hook=about-section] p")
            .map { it.text().trim() }
            .filter { it.isNotBlank() }
            .joinToString("\n")
            .ifBlank { null }

    /**
     * The presale price from the schema.org `offers` node. Loge sells on-site through Wix, so a
     * single ticket type is normal; the [AggregateOffer][https://schema.org/AggregateOffer]'s
     * `lowPrice` (the cheapest ticket, gross of the service fee) is used, falling back to a plain
     * offer's `price` or the first nested `offers[].price`. `null` for a free or price-less event.
     */
    private fun parsePresalePrice(offers: JsonNode): BigDecimal? {
        val candidates =
            listOf(
                offers.stringOrNull("lowPrice"),
                offers.stringOrNull("price"),
                offers.path("offers").firstOrNull()?.stringOrNull("price")
            )
        return candidates.firstNotNullOfOrNull { it?.toBigDecimalOrNull() }
    }
}
