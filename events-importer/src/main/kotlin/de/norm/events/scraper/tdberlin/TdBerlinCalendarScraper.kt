package de.norm.events.scraper.tdberlin

import de.norm.events.event.EventType
import de.norm.events.scraper.CalendarProperty
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.calendarEvents
import de.norm.events.scraper.parseListing
import de.norm.events.scraper.siteTime
import io.github.oshai.kotlinlogging.KotlinLogging

/**
 * Pure parser for TD Berlin's `spielplan.ics`: one `VEVENT` per performance, its start in UTC. The
 * `UID` (`date-3186`, then the host) is the performance's record, so it is the identity; every
 * performance of a play links one `/stuecke/<slug>` page. The description is the credit line
 * (`eine Klima-Fiktion von Post Theater`), then the page URL.
 */
class TdBerlinCalendarScraper {
    private val logger = KotlinLogging.logger {}

    fun scrape(calendar: String): List<ScrapedEvent> = calendarEvents(calendar).parseListing(logger, "TD Berlin performance") { parseEntry(it) }

    private fun parseEntry(entry: Map<String, CalendarProperty>): ScrapedEvent? {
        val title = entry["SUMMARY"]?.text.blankToNull()
        val url = entry["URL"]?.value.blankToNull()
        val start = entry["DTSTART"]?.siteTime()
        val id =
            entry["UID"]
                ?.value
                ?.let { RECORD_ID.find(it) }
                ?.groupValues
                ?.get(1)
        if (title == null || url == null || start == null) {
            logger.warn { "TD Berlin calendar entry '$title' lacks a title, a URL or a start, skipping it" }
            return null
        }
        if (id == null) {
            logger.warn { "TD Berlin calendar entry '$title' has no record id, skipping it" }
            return null
        }
        return ScrapedEvent(
            title = title,
            subtitle = entry["DESCRIPTION"]?.text?.let(::creditLine),
            eventType = EventType.SHOW.name,
            eventDate = start.date,
            startTime = start.time,
            sourceUrl = url,
            sourceId = "${EventSource.TD_BERLIN.sourceIdPrefix}$id"
        )
    }

    private companion object {
        val RECORD_ID = Regex("""^date-(\d+)@""")
        val SPACES = Regex("""\s+""")

        /** The description's lines before the page URL, as one line. */
        fun creditLine(description: String): String? =
            description
                .lineSequence()
                .takeWhile { !it.trim().startsWith("http") }
                .joinToString(" ")
                .replace(SPACES, " ")
                .trim()
                .blankToNull()
    }
}
