package de.norm.events.scraper.hole44

import de.norm.events.scraper.EventSource
import de.norm.events.scraper.ISO_DATE_LENGTH
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.UNRESOLVED_EVENT_DATE
import de.norm.events.scraper.descriptionText
import de.norm.events.scraper.extractEventSlug
import de.norm.events.scraper.hrefAt
import de.norm.events.scraper.inferConcertVenueType
import de.norm.events.scraper.jsonLdEvents
import de.norm.events.scraper.parseEventStatus
import de.norm.events.scraper.parseGermanDate
import de.norm.events.scraper.parseIsoDate
import de.norm.events.scraper.parseTime
import de.norm.events.scraper.promoterFromCredit
import de.norm.events.scraper.schemaDate
import de.norm.events.scraper.schemaImageUrl
import de.norm.events.scraper.schemaName
import de.norm.events.scraper.stringOrNull
import de.norm.events.scraper.textAt
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import tools.jackson.databind.JsonNode

/**
 * Pure HTML parser for Hole 44 Berlin event detail pages (`/event/<date-slug>/`).
 *
 * Each page carries a `<script type="application/ld+json">` schema.org `Event` block — the most
 * stable source (ADR-007 §"Selector Strategy" priority 1) — used for date and image. An Events Manager
 * block (`script.em-event-schema`) comes before it, its `description` an excerpt cut with `…`, so
 * [fullTextEvent] picks the block with the whole text. The description is the visible
 * `.single_event_notes` with its paragraphs, that block's text only the fallback. The
 * `single_event_header` markup adds what the overview lacks: promoter (`.event-promoter`),
 * doors time (`Einlass` in the `.details` list), support line (`.single-event-support`), the
 * ticket-shop button and the on-page image.
 *
 * Date, start time, genre and status are here too and read directly, so a successful fetch is
 * a complete event; the overview fills gaps (or stands in entirely when the fetch fails) via
 * [Hole44WebsiteImporter.fillGapsFromOverview].
 *
 * @see Hole44OverviewPageScraper for overview parsing (discovery, date, fallback).
 * @see Hole44WebsiteImporter for the HTTP fetch orchestrator.
 * @see <a href="https://hole-berlin.de/event/2026-08-02-municipal-waste/">Example detail page</a>
 */
class Hole44DetailPageScraper {
    private val logger = KotlinLogging.logger {}

    /**
     * Parses a detail page into a [ScrapedEvent], or `null` without an event title.
     *
     * @param sourceUrl the event's URL: [ScrapedEvent.sourceUrl] and the [ScrapedEvent.sourceId].
     */
    fun scrape(
        document: Document,
        sourceUrl: String
    ): ScrapedEvent? {
        val content = document.body()
        val jsonLd = fullTextEvent(document.jsonLdEvents())

        val title = content.textAt("h4.single-event-title") ?: jsonLd?.schemaName()
        if (title == null) {
            logger.warn { "Detail page has no event title, skipping" }
            return null
        }

        val slug = extractEventSlug(sourceUrl, "/event/")
        val support = content.textAt("h5.single-event-support")
        val eventType = inferConcertVenueType(title)
        // The blurb names the acts in full where the title abbreviates them — `Myki, Darlene & Nini`
        // is billed by `Myki Meeks, Darlene Mitchell, and Nini Coco` (#1832).
        val description =
            content.selectFirst(".single_event_notes")?.descriptionText()
                ?: jsonLd?.stringOrNull("description")
        return ScrapedEvent(
            title = title,
            subtitle = support,
            description = description,
            eventType = eventType,
            // Prefer the structured startDate, then the slug's ISO prefix, then the German `.details` date.
            eventDate =
                jsonLd?.schemaDate("startDate")
                    ?: parseIsoDate(slug.take(ISO_DATE_LENGTH))
                    ?: parseGermanDate(detailValue(content, "Datum"))
                    ?: UNRESOLVED_EVENT_DATE,
            doorsTime = parseTime(detailValue(content, "Einlass")),
            startTime = parseTime(detailValue(content, "Start")),
            imageUrl = jsonLd?.schemaImageUrl() ?: content.hrefAt("a.event-image"),
            // The "Tickets" button links straight to the shop (Eventim); the JSON-LD carries no offer (#1140).
            ticketUrl = content.hrefAt("a.button.ticket"),
            sourceUrl = sourceUrl,
            sourceId = "${EventSource.HOLE44.sourceIdPrefix}$slug",
            genre = parseGenres(content),
            status = parseEventStatus(content.textAt(".single_event_header span.changes").orEmpty()),
            statusNote = content.textAt(".single_event_header span.changes"),
            promoters = parsePromoter(content),
            artists = hole44Artists(title, support, eventType, description)
        )
    }
}

/** The Event block whose `description` is not an excerpt cut with `…`, else the one with the longest. */
private fun fullTextEvent(events: List<JsonNode>): JsonNode? =
    events.firstOrNull { it.stringOrNull("description")?.trimEnd()?.endsWith('…') == false }
        ?: events.maxByOrNull { it.stringOrNull("description")?.length ?: 0 }

/**
 * The `<span>` value of the `.details` row whose label contains [label] (`"Einlass"` →
 * `"19:00"`, `"Datum"` → `"02.08.2026"`), or `null`. The label is the list item's own text; the
 * value its trailing `<span>`.
 */
private fun detailValue(
    content: Element,
    label: String
): String? =
    content
        .select(".details li")
        .firstOrNull { it.ownText().contains(label, ignoreCase = true) }
        ?.textAt("span")

/**
 * The promoter from the `.event-promoter` label ("Trinity Music presents" → "Trinity Music"),
 * or empty when none is shown; the trailing "presents"/"präsentiert" credit is stripped.
 */
private fun parsePromoter(content: Element): List<String> = listOfNotNull(promoterFromCredit(content.textAt(".event-promoter")))
