package de.norm.events.festival

import de.norm.events.EVENTS_SCHEMA
import kotlinx.coroutines.reactive.awaitSingle
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.stereotype.Repository

/**
 * Links events to a festival by its `match_terms`: a whole word of the title or of the importer's `festival_hint`
 * (#7416), case ignored, on an event whose days meet the festival's. Raw SQL on `event`, as [FestivalEventCounts], so this module needs no event module.
 *
 * Only an event with no festival is linked, so a link an operator set stays. An unlinked event that still
 * matches is linked again on the next pass: to keep it out, change the festival's terms.
 * [FestivalRequest] admits only letters, digits, spaces, `&`, `'` and `-` in a term, none of them special
 * in a Postgres regex, so a term goes into the pattern unescaped.
 */
@Repository
class FestivalLinker(
    private val databaseClient: DatabaseClient
) {
    /** Links every unlinked matching event, for a festival just saved. Returns how many it linked. */
    suspend fun linkAll(): Long =
        databaseClient
            .sql(linkSql(""))
            .fetch()
            .rowsUpdated()
            .awaitSingle()

    /** Links the unlinked matching events of one import source, after its run. Returns how many it linked. */
    suspend fun linkSource(eventSourceId: Long): Long =
        databaseClient
            .sql(linkSql("AND ev.event_source_id = :sourceId"))
            .bind("sourceId", eventSourceId)
            .fetch()
            .rowsUpdated()
            .awaitSingle()

    /** Links one event, if it has no festival and matches, after an admin save. Returns 1 or 0. */
    suspend fun linkEvent(eventId: Long): Long =
        databaseClient
            .sql(linkSql("AND ev.id = :eventId"))
            .bind("eventId", eventId)
            .fetch()
            .rowsUpdated()
            .awaitSingle()

    // When two festivals match one event, the one with the lower id wins.
    private fun linkSql(narrowing: String) =
        """
        UPDATE $EVENTS_SCHEMA.event e
        SET festival_id = m.festival_id
        FROM (
            SELECT DISTINCT ON (ev.id) ev.id AS event_id, f.id AS festival_id
            FROM $EVENTS_SCHEMA.event ev
            JOIN $EVENTS_SCHEMA.festival f
              ON ev.event_date <= f.last_day
             AND coalesce(ev.end_date, ev.event_date) >= f.first_day
             AND EXISTS (
                 SELECT 1 FROM unnest(f.match_terms) t
                 WHERE ev.title ~* ('\m' || t || '\M') OR ev.festival_hint ~* ('\m' || t || '\M')
             )
            WHERE ev.festival_id IS NULL $narrowing
            ORDER BY ev.id, f.id
        ) m
        WHERE e.id = m.event_id
        """.trimIndent()
}
