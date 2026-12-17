package de.norm.events.scraper.meinfreundharvey

import de.norm.events.event.EventType
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import java.time.Clock
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters

/**
 * One undated weekly show on Mein Freund Harvey's programme page: everything an event needs but
 * the date, which [toScrapedEvents] supplies once a week over a rolling horizon, as Havanna does.
 */
data class MeinFreundHarveyWeeklyShow(
    val dayOfWeek: DayOfWeek,
    val title: String,
    /** The show's format line, `English Stand-up Comedy` or `Live Jazz am Piano, Eintritt frei`. */
    val subtitle: String? = null,
    val startTime: LocalTime,
    val endTime: LocalTime? = null,
    /** The comedian who hosts the show; the page never names the changing guests. */
    val host: String? = null,
    val ticketUrl: String? = null,
    val eventType: EventType,
    val genre: String? = null,
    val free: Boolean = false,
    val sourceUrl: String
) {
    /**
     * One event per week from the next [dayOfWeek] on or after today, for [weeks] weeks. The
     * `sourceId` is the date and the start time, which stay put when a show is renamed; the stale
     * cleanup removes an occurrence the page stops naming.
     */
    fun toScrapedEvents(
        clock: Clock,
        weeks: Int = OCCURRENCE_WEEKS
    ): List<ScrapedEvent> {
        val first = LocalDate.now(clock).with(TemporalAdjusters.nextOrSame(dayOfWeek))
        return (0 until weeks).map { toScrapedEvent(first.plusWeeks(it.toLong())) }
    }

    private fun toScrapedEvent(date: LocalDate): ScrapedEvent =
        ScrapedEvent(
            title = title,
            subtitle = subtitle,
            eventType = eventType.name,
            eventDate = date,
            startTime = startTime,
            // An end time needs an end date; a show that ran past midnight ends the next day.
            endDate = endTime?.let { if (it < startTime) date.plusDays(1) else date },
            endTime = endTime,
            sourceUrl = sourceUrl,
            sourceId = "${EventSource.MEIN_FREUND_HARVEY.sourceIdPrefix}$date-${startTime.format(ID_TIME)}",
            ticketUrl = ticketUrl,
            genre = genre,
            free = free,
            artists = listOfNotNull(host?.let { ScrapedArtist(it) })
        )

    companion object {
        /** Eight weeks, as at Havanna: a month-ahead view, and no further than a standing schedule plausibly holds. */
        const val OCCURRENCE_WEEKS: Int = 8

        private val ID_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("HHmm")
    }
}
