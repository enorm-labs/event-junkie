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
 * Wix can refuse the page's visitor token, which is then replaced once. Any other month that fails ends the walk, and the
 * result is not [ReadEach.complete], so the stale cleanup leaves what the run did not reach.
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
        val months = MonthRequests(calendar, pageUrl)
        val seen = listed.mapNotNullTo(mutableSetOf()) { it.stringOrNull("id") }
        val later = mutableListOf<JsonNode>()
        var quiet = 0
        for (offset in 0L..<MAX_MONTHS) {
            val events = readMonth(months, first.plusMonths(offset)) ?: return ReadEach(later, complete = false)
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
        months: MonthRequests,
        month: YearMonth
    ): List<JsonNode>? {
        val body =
            try {
                months.fetch(month)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logger.at(Level.WARN) {
                    message = "Failed to fetch the Wix Events calendar of $source for $month; later months were not read"
                    cause = e
                    payload = mapOf(LogFields.URL to months.urlOf(month))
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

    /** The requests of one walk, which replace a refused visitor token once. */
    private inner class MonthRequests(
        private var calendar: WixEventsCalendar,
        private val pageUrl: String
    ) {
        private var tokenReplaced = false

        fun urlOf(month: YearMonth): String = calendar.monthUrl(pageUrl, month)

        suspend fun fetch(month: YearMonth): String =
            try {
                ask(month)
            } catch (e: HttpFetchException) {
                if (tokenReplaced || e.statusCode !in REFUSALS) throw e
                tokenReplaced = true
                logger.info { "The Wix Events calendar of $source refused the page's visitor token with ${e.statusCode}; asking for a fresh one" }
                calendar = calendar.withToken(freshToken() ?: throw e)
                ask(month)
            }

        private suspend fun ask(month: YearMonth): String = apiClient.fetchJson(urlOf(month), calendar.token)

        /** The answer also holds the visitor's session ids, so no part of it is logged. */
        private suspend fun freshToken(): String? {
            val answer = apiClient.fetchJson(calendar.tokenUrl(pageUrl))
            val token =
                SCRAPER_JSON
                    .readTreeOrNull(answer, logger) { "Failed to parse the visitor tokens of $source" }
                    ?.let(::wixEventsTokenOf)
            if (token == null) logger.warn { "The visitor tokens of $source name none for Wix Events" }
            return token
        }
    }

    private companion object {
        /** Wix has answered 401 for an old token (#7914) and 403 for none. */
        val REFUSALS = setOf(401, 403)

        /** Two, so that a summer break of a month does not end the walk. */
        const val QUIET_MONTHS = 2

        /** A runaway guard: the venues read this way plan about five months ahead. */
        const val MAX_MONTHS = 12
    }
}
