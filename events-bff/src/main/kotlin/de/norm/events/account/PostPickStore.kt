package de.norm.events.account

import de.norm.events.EVENTS_SCHEMA
import de.norm.events.common.required
import kotlinx.coroutines.flow.toList
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.r2dbc.core.awaitRowsUpdated
import org.springframework.r2dbc.core.flow
import org.springframework.stereotype.Component
import java.time.Instant

/** The rows of `accounts.post_pick` (V374): the events picked for the Instagram posts. One shared list, with no account in it. */
@Component
class PostPickStore(
    private val db: DatabaseClient
) {
    /** The slugs of the picked events that still exist. */
    suspend fun slugs(): List<String> =
        db
            .sql("SELECT e.slug FROM accounts.post_pick p JOIN $EVENTS_SCHEMA.event e ON e.id = p.event_id ORDER BY e.event_date, e.slug")
            .map { row -> row.required("slug", String::class.java) }
            .flow()
            .toList()

    /** Picks the event. Picking it again keeps the first date. */
    suspend fun add(
        eventId: Long,
        now: Instant
    ): Boolean =
        db
            .sql("INSERT INTO accounts.post_pick (event_id, picked_at) VALUES (:event, :now) ON CONFLICT (event_id) DO NOTHING")
            .bind("event", eventId)
            .bind("now", now)
            .fetch()
            .awaitRowsUpdated() > 0

    suspend fun remove(eventId: Long): Boolean =
        db
            .sql("DELETE FROM accounts.post_pick WHERE event_id = :event")
            .bind("event", eventId)
            .fetch()
            .awaitRowsUpdated() > 0

    /** Picks whose event no longer exists: removed by the importer, or merged away. */
    suspend fun deleteOrphans(): Long =
        db
            .sql("DELETE FROM accounts.post_pick p WHERE NOT EXISTS (SELECT 1 FROM $EVENTS_SCHEMA.event e WHERE e.id = p.event_id)")
            .fetch()
            .awaitRowsUpdated()
}
