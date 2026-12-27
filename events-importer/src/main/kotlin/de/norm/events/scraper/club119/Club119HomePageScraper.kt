package de.norm.events.scraper.club119

import de.norm.events.event.ArtistRole
import de.norm.events.event.EventType
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.SCRAPER_JS_LITERAL
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.balancedJsonAt
import de.norm.events.scraper.endOn
import de.norm.events.scraper.germanDecimals
import de.norm.events.scraper.parseIsoDate
import de.norm.events.scraper.parseListing
import de.norm.events.scraper.parseTime
import de.norm.events.scraper.readTreeOrNull
import de.norm.events.scraper.splitBackToBack
import de.norm.events.scraper.stringOrNull
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import tools.jackson.databind.JsonNode

/**
 * Pure parser for [119]'s homepage, which writes its whole programme by hand into a script as `const EVENTS = [...]`,
 * a JavaScript literal with unquoted keys and single-quoted strings, and draws the list from it in the browser.
 *
 * - **`url` is the night's Resident Advisor page**, the ticket link; its id keys the event, and a night without one is
 *   keyed by its date.
 * - **`from` is a lowest price in euros and `price` a printed range**; most nights have neither.
 * - The club programmes techno nights, so every event is [EventType.PARTY] and every act a DJ.
 */
class Club119HomePageScraper {
    private val logger = KotlinLogging.logger {}

    fun scrape(
        document: Document,
        sourceUrl: String
    ): List<ScrapedEvent> {
        val literal =
            document.select("script").firstNotNullOfOrNull { script ->
                val data = script.data()
                EVENTS_MARKER.find(data)?.let { balancedJsonAt(data, it.range.last) }
            }
        if (literal == null) {
            logger.warn { "[119] page has no EVENTS list" }
            return emptyList()
        }
        val rows = SCRAPER_JS_LITERAL.readTreeOrNull(literal, logger) { "Unreadable EVENTS list on the [119] page" } ?: return emptyList()
        return rows.toList().parseListing(logger, "[119] event", url = sourceUrl) { toEvent(it, sourceUrl) }
    }

    private fun toEvent(
        row: JsonNode,
        sourceUrl: String
    ): ScrapedEvent? {
        val title = row.stringOrNull("title")
        val eventDate = row.stringOrNull("date")?.let(::parseIsoDate)
        if (title == null || eventDate == null) {
            logger.warn { "[119] event '${row.stringOrNull("url")}' has no title or date, skipping" }
            return null
        }
        val ticketUrl = row.stringOrNull("url")?.takeIf { it.startsWith("https://") }
        val key = ticketUrl?.let { RA_EVENT_ID.find(it)?.let { match -> "ra-${match.groupValues[1]}" } } ?: eventDate.toString()
        val startTime = parseTime(row.stringOrNull("start"))
        val endTime = parseTime(row.stringOrNull("end"))
        val price = row.stringOrNull("price")
        val from = row.path("from").takeIf { it.isNumber }?.decimalValue()
        return ScrapedEvent(
            title = title,
            eventDate = eventDate,
            startTime = startTime,
            endDate = endTime?.let { endOn(eventDate, startTime, it) },
            endTime = endTime,
            eventType = EventType.PARTY.name,
            sourceUrl = sourceUrl.substringBefore('#') + PROGRAMME_FRAGMENT,
            sourceId = "${EventSource.CLUB_119.sourceIdPrefix}$key",
            ticketUrl = ticketUrl,
            pricePresale = from ?: price?.let(::germanDecimals)?.minOrNull(),
            priceNote = price ?: from?.let { "ab ${it.toPlainString()} €" },
            artists = row.path("lineup").mapNotNull { it.asString("").trim().takeIf(String::isNotBlank) }.flatMap(::toActs)
        )
    }

    private fun toActs(name: String): List<ScrapedArtist> = splitBackToBack(ScrapedArtist(name = name, role = ArtistRole.DJ))

    private companion object {
        private val EVENTS_MARKER = Regex("""\bEVENTS\s*=\s*\[""")
        private val RA_EVENT_ID = Regex("""ra\.co/events/(\d+)""")
        private const val PROGRAMME_FRAGMENT = "#programm"
    }
}
