package de.norm.events.scraper.ballhausspandau

import de.norm.events.event.EventType
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.PADDED_GERMAN_DATE
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.cleanEventTitle
import de.norm.events.scraper.hrefAt
import de.norm.events.scraper.imgSrcAt
import de.norm.events.scraper.lastPathSegment
import de.norm.events.scraper.parseListing
import de.norm.events.scraper.parseTime
import de.norm.events.scraper.textAt
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.time.LocalDate

/**
 * The fragment Tickera's events-listing widget loads from `admin-ajax.php`: one `.tc-single-event` per night, with the
 * poster, an `h5` link to the event page and `31.12.2026 21:00 - 01.01.2027 05:00`. The dates come from the plugin's own
 * fields, so they are exact, where the event text writes them in a different way on each page. A night titled
 * `geschlossen` is a closed date, not an event.
 */
class BallhausSpandauListingScraper {
    private val logger = KotlinLogging.logger {}

    fun scrape(
        document: Document,
        baseUrl: String
    ): List<ScrapedEvent> = document.select(".tc-single-event:has(h5)").parseListing(logger, "Ballhaus Spandau event", url = baseUrl) { parseEvent(it) }

    private fun parseEvent(item: Element): ScrapedEvent? {
        val (title, soldOut) = cleanEventTitle(item.textAt("h5").orEmpty())
        val link = item.hrefAt("h5 a")
        if (title.isBlank() || link == null) {
            logger.warn { "Ballhaus Spandau event has no title or no link, skipping" }
            return null
        }
        if (CLOSED_DATE.matches(title)) {
            logger.info { "Ballhaus Spandau marks $link as closed, skipping" }
            return null
        }
        val schedule = SCHEDULE.find(item.textAt(".tc-event-date").orEmpty())
        val eventDate = schedule?.let { parseDate(it.groupValues[1]) }
        if (eventDate == null) {
            logger.warn { "Ballhaus Spandau event '$title' has no parseable date, skipping" }
            return null
        }
        val (_, _, start, endDate, endTime) = schedule.destructured
        return ScrapedEvent(
            title = title,
            eventType = EventType.PARTY.name,
            eventDate = eventDate,
            startTime = parseTime(start),
            endDate = parseDate(endDate)?.takeIf { it != eventDate },
            endTime = parseTime(endTime),
            imageUrl = item.imgSrcAt(".tc-get-featured-image img"),
            sourceUrl = link,
            sourceId = "${EventSource.BALLHAUS_SPANDAU.sourceIdPrefix}${lastPathSegment(link)}",
            soldOut = soldOut
        )
    }

    private fun parseDate(text: String): LocalDate? = runCatching { LocalDate.parse(text, PADDED_GERMAN_DATE) }.getOrNull()
}

/** `31.12.2026 21:00 - 01.01.2027 05:00`; a start or an end can come without its time (`01.01.2027 - 03.01.2027 05:00`). */
private val SCHEDULE = Regex("""(\d{2}\.\d{2}\.\d{4})(\s+(\d{1,2}:\d{2}))?\s*-\s*(\d{2}\.\d{2}\.\d{4})?\s*(\d{1,2}:\d{2})?""")

private val CLOSED_DATE = Regex("""geschlossen\b.*""", RegexOption.IGNORE_CASE)
