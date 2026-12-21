package de.norm.events.scraper.theplayce

import de.norm.events.scraper.EventSource
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.forChildrenIf
import java.time.Clock
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.Month
import java.time.MonthDay
import java.time.temporal.TemporalAdjusters

/** One entry of the Potsdamer Platz calendar at The Playce: a dated event, or a night that runs every [weekday]. */
data class ThePlayceEntry(
    val slug: String,
    val title: String,
    val subtitle: String?,
    val description: String?,
    val eventType: String,
    /** Berlin time. For a weekly night, its first evening. */
    val start: LocalDateTime,
    /** Berlin time. For a weekly night, the day the series ends, when the calendar names one. */
    val end: LocalDateTime?,
    val endTime: LocalTime?,
    /** The day a weekly night runs on, or `null` for a dated event. */
    val weekday: DayOfWeek?,
    val free: Boolean,
    val forChildren: Boolean,
    val imageUrl: String?
) {
    /**
     * The dated event, or a weekly night's evenings in the next [WEEKS] weeks (ADR-007, "Undated Recurring Programmes").
     *
     * An evening on [HOLIDAYS] is left out. The calendar never says whether the bar opens then, and these are the days on
     * which a food hall in a shopping centre most likely does not.
     */
    fun toScrapedEvents(
        clock: Clock,
        eventsUrl: String
    ): List<ScrapedEvent> {
        if (weekday == null) return listOf(event(start.toLocalDate(), end?.toLocalDate(), slug, eventsUrl))
        val lastDay = end?.toLocalDate()?.takeIf { it > start.toLocalDate() }
        val firstDay = maxOf(LocalDate.now(clock), start.toLocalDate()).with(TemporalAdjusters.nextOrSame(weekday))
        return (0L until WEEKS)
            .map(firstDay::plusWeeks)
            .filter { MonthDay.from(it) !in HOLIDAYS && (lastDay == null || it <= lastDay) }
            .map { event(it, it.takeIf { endTime != null }, "$slug-$it", eventsUrl) }
    }

    private fun event(
        day: LocalDate,
        lastDay: LocalDate?,
        key: String,
        eventsUrl: String
    ): ScrapedEvent =
        ScrapedEvent(
            title = title,
            subtitle = subtitle,
            description = description,
            eventType = eventType,
            eventDate = day,
            startTime = start.toLocalTime(),
            endDate = lastDay,
            endTime = endTime,
            imageUrl = imageUrl,
            sourceUrl = "${eventsUrl.trimEnd('/')}/$slug",
            sourceId = "${EventSource.THE_PLAYCE.sourceIdPrefix}$key",
            free = free
        ).forChildrenIf("Kids".takeIf { forChildren })

    companion object {
        /** The horizon of Havanna's nights: a month ahead is covered, and the guess stays short. */
        const val WEEKS = 8L

        private const val CHRISTMAS_EVE = 24
        private const val BOXING_DAY = 26
        private const val NEW_YEARS_EVE = 31

        private val HOLIDAYS: Set<MonthDay> =
            (CHRISTMAS_EVE..BOXING_DAY).map { MonthDay.of(Month.DECEMBER, it) }.toSet() +
                MonthDay.of(Month.DECEMBER, NEW_YEARS_EVE) + MonthDay.of(Month.JANUARY, 1)
    }
}
