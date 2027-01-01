package de.norm.events.scraper

import io.github.oshai.kotlinlogging.KotlinLogging
import io.github.oshai.kotlinlogging.Level
import kotlinx.coroutines.CancellationException
import org.jsoup.nodes.Document
import tools.jackson.databind.JsonNode
import java.time.YearMonth

/**
 * Reads the whole programme of a Wix Events page whose payload stops early: a calendar at its month, a list at its page size.
 * The rest comes from the calendar's month endpoint ([WixEventsCalendar]), one request per month, until [QUIET_MONTHS] in a
 * row add no event.
 *
 * A month that fails ends the walk, and the result is not [ReadEach.complete], so the stale cleanup leaves what the run did
 * not reach.
 */
internal class WixProgrammeReader(
    private val apiClient: ApiClient,
    private val source: EventSource
) {
    private val logger = KotlinLogging.logger {}

    /**
     * The event nodes of [document]'s widget, then those of the later months that it does not hold.
     *
     * @param firstMonth the month to ask for first, given the one the page shows, which a list widget does not name.
     */
    suspend fun read(
        document: Document,
        pageUrl: String,
        firstMonth: (YearMonth?) -> YearMonth?
    ): ReadEach<JsonNode> {
        val widget = WixEventsWarmupData.eventsWidget(document, source) ?: return ReadEach(emptyList(), complete = false)
        val listed = WixEventsWarmupData.eventsOf(widget)?.toList().orEmpty()
        val calendar = wixCalendarOf(widget)
        val first = firstMonth(calendar?.month)
        if (calendar == null || first == null) {
            logger.warn { "The Wix Events page of $source names no month, component or visitor token; its later months were not read" }
            return ReadEach(listed, complete = false)
        }
        val later = readMonths(calendar, pageUrl, first, listed)
        return ReadEach(listed + later.items, later.complete)
    }

    /** The events from [first] on that [listed] does not hold. Neighbouring months overlap by about two weeks each way. */
    private suspend fun readMonths(
        calendar: WixEventsCalendar,
        pageUrl: String,
        first: YearMonth,
        listed: List<JsonNode>
    ): ReadEach<JsonNode> {
        val seen = listed.mapNotNullTo(mutableSetOf()) { it.stringOrNull("id") }
        val later = mutableListOf<JsonNode>()
        var quiet = 0
        for (offset in 0L..<MAX_MONTHS) {
            val events = readMonth(calendar, pageUrl, first.plusMonths(offset)) ?: return ReadEach(later, complete = false)
            val added = events.filter { event -> event.stringOrNull("id")?.let(seen::add) == true }
            later += added
            quiet = if (added.isEmpty()) quiet + 1 else 0
            if (quiet == QUIET_MONTHS) return ReadEach(later, complete = true)
        }
        logger.warn { "The Wix Events calendar of $source hit the $MAX_MONTHS-month cap before the programme ended; later months were not read" }
        return ReadEach(later, complete = false)
    }

    /** One month's events, or null with a warning when the request fails or the answer is not that month. */
    @Suppress("TooGenericExceptionCaught") // Intentional: a failed month must not cost the ones already read
    private suspend fun readMonth(
        calendar: WixEventsCalendar,
        pageUrl: String,
        month: YearMonth
    ): List<JsonNode>? {
        val monthUrl = calendar.monthUrl(pageUrl, month)
        val body =
            try {
                apiClient.fetchJson(monthUrl, calendar.token)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logger.at(Level.WARN) {
                    message = "Failed to fetch the Wix Events calendar of $source for $month; later months were not read"
                    cause = e
                    payload = mapOf(LogFields.URL to monthUrl)
                }
                return null
            }
        val events =
            SCRAPER_JSON
                .readTreeOrNull(body, logger) { "Failed to parse the Wix Events calendar of $source for $month" }
                ?.path("events")
                ?.takeIf { it.isArray }
                ?.toList()
        if (events == null || events.any { endsBefore(it, month.minusMonths(1)) }) {
            logger.warn { "The Wix Events calendar of $source did not answer with $month; later months were not read" }
            return null
        }
        return events
    }

    /** Wix answers an unread `referenceDate` with the current month, which would pass for a month that adds nothing. */
    private fun endsBefore(
        event: JsonNode,
        month: YearMonth
    ): Boolean {
        val schedule = parseWixSchedule(event.path("scheduling").path("config"))
        return (schedule.endDate ?: schedule.date)?.isBefore(month.atDay(1)) == true
    }

    private companion object {
        /** Two, so that a summer break of a month does not end the walk. */
        const val QUIET_MONTHS = 2

        /** A runaway guard: the venues read this way plan about five months ahead. */
        const val MAX_MONTHS = 12
    }
}
