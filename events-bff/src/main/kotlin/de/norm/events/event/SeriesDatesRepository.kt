package de.norm.events.event

import de.norm.events.EVENTS_SCHEMA
import io.r2dbc.spi.Readable
import kotlinx.coroutines.reactive.awaitSingle
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.stereotype.Repository
import java.time.LocalDate
import java.time.LocalTime
import java.time.temporal.ChronoUnit

/**
 * The other upcoming dates of an event's recurring night (#6931): the rows at its venue whose title has the same
 * [seriesKey]. Derived on each page view; nothing stores a series.
 */
@Repository
class SeriesDatesRepository(
    private val databaseClient: DatabaseClient
) {
    suspend fun forEvent(
        event: EventEntity,
        today: LocalDate
    ): SeriesDates {
        val eventId = event.requiredId()
        val rows =
            databaseClient
                .sql(
                    """
                    SELECT e.id, e.slug, e.event_date, e.start_time, e.status, e.sold_out,
                           count(*) OVER () AS dates,
                           min(e.event_date) OVER () AS first_date,
                           max(e.event_date) OVER () AS last_date
                    FROM $EVENTS_SCHEMA.event e
                    WHERE e.venue_id = :venueId
                      AND e.event_date >= :today
                      AND e.status NOT IN ('CANCELLED', 'POSTPONED')
                      AND ${seriesKey("e.title")} = ${seriesKey(":title")}
                    ORDER BY e.event_date, e.start_time NULLS LAST, e.id
                    LIMIT :limit
                    """.trimIndent()
                ).bind("venueId", event.venueId)
                .bind("today", today)
                .bind("title", event.title)
                .bind("limit", LIMIT + 1)
                .map { row: Readable -> row.toRow() }
                .all()
                .collectList()
                .awaitSingle()
        val group = rows.firstOrNull() ?: return SeriesDates(emptyList(), followable = false)
        return SeriesDates(
            dates = rows.filter { it.id != eventId }.take(LIMIT).map { it.response },
            followable = event.eventType != EventType.SHOW.name && isRecurring(group.dates, group.firstDate, group.lastDate)
        )
    }

    private class Row(
        val id: Long,
        val response: SeriesDateResponse,
        val dates: Long,
        val firstDate: LocalDate,
        val lastDate: LocalDate
    )

    private fun Readable.toRow() =
        Row(
            id = requireNotNull(get("id", Long::class.javaObjectType)),
            response =
                SeriesDateResponse(
                    slug = requireNotNull(get("slug", String::class.java)),
                    eventDate = requireNotNull(get("event_date", LocalDate::class.java)),
                    startTime = get("start_time", LocalTime::class.java),
                    status = requireNotNull(get("status", String::class.java)),
                    soldOut = get("sold_out", Boolean::class.javaObjectType) == true
                ),
            dates = requireNotNull(get("dates", Long::class.javaObjectType)),
            firstDate = requireNotNull(get("first_date", LocalDate::class.java)),
            lastDate = requireNotNull(get("last_date", LocalDate::class.java))
        )

    companion object {
        /** The most other dates a page lists. A daily night has over a hundred. */
        const val LIMIT = 12

        /** A night, not a run: three dates or more, on average [MIN_AVERAGE_GAP_DAYS] apart, as a weekly or monthly one is. */
        const val MIN_DATES = 3L
        const val MIN_AVERAGE_GAP_DAYS = 3L

        fun isRecurring(
            dates: Long,
            first: LocalDate,
            last: LocalDate
        ): Boolean = dates >= MIN_DATES && ChronoUnit.DAYS.between(first, last) >= MIN_AVERAGE_GAP_DAYS * (dates - 1)
    }
}

/** A recurring night: its venue and its series key, as an event's title gives them (#6935). */
data class SeriesKey(
    val venueId: Long,
    val key: String
)

/** The other dates of an event's night, and whether the night recurs as a series (#6931). */
class SeriesDates(
    val dates: List<SeriesDateResponse>,
    val followable: Boolean
)
