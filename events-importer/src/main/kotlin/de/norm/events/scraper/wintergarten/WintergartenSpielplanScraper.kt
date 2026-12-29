package de.norm.events.scraper.wintergarten

import de.norm.events.event.EventType
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.attrAt
import de.norm.events.scraper.collapseShowRuns
import de.norm.events.scraper.collapseWhitespace
import de.norm.events.scraper.lastPathSegment
import de.norm.events.scraper.parseClockPrefix
import de.norm.events.scraper.parseGermanDate
import de.norm.events.scraper.parseListing
import de.norm.events.scraper.textAt
import de.norm.events.slug.SlugGenerator
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

/**
 * Pure HTML parser for the Wintergarten Varieté's Spielplan (`/spielplan/`). A `div.plan-row` is one
 * performance in the full list, a `template` the page opens in a lightbox. The preview above it repeats
 * the next weeks. A row holds the date `22.12.2026`, the time, the show's name, its status and an Eventim link.
 * The rows do not link the show page, so the page's own menu matches a name to it.
 *
 * A show that plays almost daily for weeks is one run ([collapseShowRuns]), keyed on its page.
 */
class WintergartenSpielplanScraper {
    private val logger = KotlinLogging.logger {}

    fun scrape(
        document: Document,
        baseUrl: String
    ): List<ScrapedEvent> {
        val pages = showPages(document)
        val performances =
            document.select("template.js-lightbox-rows div.plan-row").parseListing(logger, "Wintergarten performance", url = baseUrl) {
                parseRow(it, pages)
            }
        return performances.collapseShowRuns { event -> event.sourceId.substringBefore("-${event.eventDate}") }
    }

    private fun parseRow(
        row: Element,
        pages: Map<String, String>
    ): ScrapedEvent? {
        val title = row.textAt(".plan-name")
        val date = parseGermanDate(row.selectFirst(".plan-date")?.ownText())
        if (title == null || date == null) {
            logger.warn { "Wintergarten row without a name or a date ($title, $date), skipping it" }
            return null
        }
        val time = parseClockPrefix(row.textAt(".plan-time"))
        val page = pages[normalized(title)] ?: pages.entries.firstOrNull { (name, _) -> name.startsWith("${normalized(title)} - ") }?.value
        val key = page?.let(::lastPathSegment) ?: SlugGenerator.slugify(title)
        val status = row.textAt(".plan-status").orEmpty()
        return ScrapedEvent(
            title = title,
            eventType = EventType.SHOW.name,
            eventDate = date,
            startTime = time,
            sourceUrl = page ?: SPIELPLAN,
            sourceId = "${EventSource.WINTERGARTEN.sourceIdPrefix}$key-$date-${time?.toString()?.replace(":", "") ?: "day"}",
            ticketUrl = row.attrAt("a.btn[href]", "href"),
            soldOut = status.equals("Ausverkauft", ignoreCase = true)
        )
    }

    private companion object {
        const val SPIELPLAN = "https://wintergarten-berlin.de/spielplan/"

        /** The menu's show links: `DISCO - Acrobatics · Dinner · Dance` → `/shows-und-tickets/disco/`. */
        fun showPages(document: Document): Map<String, String> =
            document
                .select("a[href*=/shows-und-tickets/]:has(.mega-title)")
                .mapNotNull { link -> link.textAt(".mega-title")?.let { normalized(it) to link.absUrl("href") } }
                .filter { it.second.isNotBlank() }
                .toMap()

        fun normalized(name: String): String =
            name
                .lowercase()
                .replace(Regex("""\s*[–-]\s*"""), " - ")
                .collapseWhitespace()
    }
}
