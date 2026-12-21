package de.norm.events.account

import de.norm.events.EVENTS_SCHEMA
import de.norm.events.common.required
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.r2dbc.core.awaitOneOrNull
import org.springframework.r2dbc.core.awaitRowsUpdated
import org.springframework.stereotype.Component
import java.time.Instant

/**
 * "Our pick" from the event page (#7025): `events.event.featured_until`, the one column of `events` the BFF may write (V379).
 * The admin app sets the same column, so the badge, the lead card and its Picks page need no second source.
 */
@Component
class FeaturedPickStore(
    private val db: DatabaseClient
) {
    /**
     * Picks the event until the end of its last day in Berlin, and answers that end. Null when that end is not after [now]:
     * the event is over, and the stored pick stays as it was.
     */
    suspend fun pick(
        eventId: Long,
        now: Instant
    ): Instant? =
        db
            .sql(
                "UPDATE $EVENTS_SCHEMA.event SET featured_until = $LAST_DAY_ENDS WHERE id = :event AND $LAST_DAY_ENDS > :now RETURNING featured_until"
            ).bind("event", eventId)
            .bind("now", now)
            .map { row -> row.required("featured_until", Instant::class.java) }
            .awaitOneOrNull()

    /** Whether the event is "Our pick" at [now], by the same rule as the public `featured`. */
    suspend fun isPicked(
        eventId: Long,
        now: Instant
    ): Boolean =
        db
            .sql("SELECT 1 AS picked FROM $EVENTS_SCHEMA.event WHERE id = :event AND featured_until > :now")
            .bind("event", eventId)
            .bind("now", now)
            .map { _ -> true }
            .awaitOneOrNull() ?: false

    /** Clears the pick, whoever set it. Answers whether there was one. */
    suspend fun clear(eventId: Long): Boolean =
        db
            .sql("UPDATE $EVENTS_SCHEMA.event SET featured_until = NULL WHERE id = :event AND featured_until IS NOT NULL")
            .bind("event", eventId)
            .fetch()
            .awaitRowsUpdated() > 0

    private companion object {
        /** Midnight in Berlin after the event's last day: `end_date` for a run of days, else `event_date`. */
        const val LAST_DAY_ENDS = "((coalesce(end_date, event_date) + 1)::timestamp AT TIME ZONE 'Europe/Berlin')"
    }
}
