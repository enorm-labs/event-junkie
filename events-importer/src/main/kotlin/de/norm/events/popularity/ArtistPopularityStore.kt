package de.norm.events.popularity

import de.norm.events.EVENTS_SCHEMA
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.reactive.awaitSingle
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.r2dbc.core.flow
import org.springframework.stereotype.Repository
import java.time.Instant
import java.time.LocalDate

/** An artist the pass reads, with its MusicBrainz id, which only an EXACT match holds (CHECK `artist_musicbrainz_id_only_when_exact`). */
data class PopularityTarget(
    val artistId: Long,
    val musicbrainzId: String
)

/** The best-known act of one event, by ListenBrainz listeners. */
data class EventTopAct(
    val eventId: Long,
    val eventSlug: String,
    val artistName: String,
    val listeners: Int
)

/** Reads the acts billed in a window, and writes the listener columns of V397. Nothing else writes them. */
@Repository
class ArtistPopularityStore(
    private val databaseClient: DatabaseClient
) {
    /** Every artist billed on an event from [from] to [to], inclusive, that has a MusicBrainz id. */
    suspend fun targets(
        from: LocalDate,
        to: LocalDate
    ): List<PopularityTarget> =
        databaseClient
            .sql(
                """
                SELECT DISTINCT a.id, a.musicbrainz_id
                FROM $EVENTS_SCHEMA.artist a
                JOIN $EVENTS_SCHEMA.event_artist ea ON ea.artist_id = a.id
                JOIN $EVENTS_SCHEMA.event e ON e.id = ea.event_id
                WHERE e.event_date BETWEEN :from AND :to
                  AND a.musicbrainz_id IS NOT NULL
                ORDER BY a.id
                """.trimIndent()
            ).bind("from", from)
            .bind("to", to)
            .map { row, _ ->
                PopularityTarget(
                    artistId = requireNotNull(row.get("id", Number::class.java)).toLong(),
                    musicbrainzId = requireNotNull(row.get("musicbrainz_id", String::class.java))
                )
            }.flow()
            .toList()

    /** Sets the listener count of each artist in [counts], null for "read, no count", and stamps [readAt]. */
    suspend fun storeListeners(
        counts: Map<Long, Int?>,
        readAt: Instant
    ): Long {
        if (counts.isEmpty()) return 0
        return databaseClient
            .sql(
                "UPDATE $EVENTS_SCHEMA.artist a SET listenbrainz_listeners = s.count, listenbrainz_read_at = :readAt " +
                    "FROM unnest(:ids::bigint[], :counts::integer[]) AS s(id, count) WHERE a.id = s.id"
            ).bind("ids", counts.keys.toTypedArray())
            .bind("counts", counts.values.toTypedArray())
            .bind("readAt", readAt)
            .fetch()
            .rowsUpdated()
            .awaitSingle()
    }

    /** Per event from [from] to [to] with a counted act, its act with the most listeners. */
    suspend fun topActs(
        from: LocalDate,
        to: LocalDate
    ): List<EventTopAct> =
        databaseClient
            .sql(
                """
                SELECT DISTINCT ON (e.id) e.id, e.slug, a.name, a.listenbrainz_listeners
                FROM $EVENTS_SCHEMA.event e
                JOIN $EVENTS_SCHEMA.event_artist ea ON ea.event_id = e.id
                JOIN $EVENTS_SCHEMA.artist a ON a.id = ea.artist_id
                WHERE e.event_date BETWEEN :from AND :to
                  AND a.listenbrainz_listeners IS NOT NULL
                  AND a.musicbrainz_id IS NOT NULL
                ORDER BY e.id, a.listenbrainz_listeners DESC, a.id
                """.trimIndent()
            ).bind("from", from)
            .bind("to", to)
            .map { row, _ ->
                EventTopAct(
                    eventId = requireNotNull(row.get("id", Number::class.java)).toLong(),
                    eventSlug = requireNotNull(row.get("slug", String::class.java)),
                    artistName = requireNotNull(row.get("name", String::class.java)),
                    listeners = requireNotNull(row.get("listenbrainz_listeners", Number::class.java)).toInt()
                )
            }.flow()
            .toList()
}
