package de.norm.events.artist

import de.norm.events.EVENTS_SCHEMA
import kotlinx.coroutines.flow.Flow
import org.springframework.data.domain.Pageable
import org.springframework.data.r2dbc.repository.Modifying
import org.springframework.data.r2dbc.repository.Query
import org.springframework.data.repository.kotlin.CoroutineCrudRepository

interface ArtistRepository : CoroutineCrudRepository<ArtistEntity, Long> {
    fun findAllBy(pageable: Pageable): Flow<ArtistEntity>

    suspend fun findBySlug(slug: String): ArtistEntity?

    fun findBySlugIn(slugs: Collection<String>): Flow<ArtistEntity>

    /**
     * Inserts an artist only if its [slug] is not already taken, returning the number of rows
     * inserted (`1` if created, `0` if it already existed).
     *
     * `ON CONFLICT DO NOTHING` makes this a no-op instead of raising on a duplicate slug, so a
     * concurrent import that inserts the same artist first does **not** abort the caller's
     * transaction — the Postgres pitfall that a caught unique-violation still poisons the
     * surrounding transaction. `created_at`/`updated_at` fall back to their `DEFAULT now()`.
     */
    @Modifying
    @Query("INSERT INTO $EVENTS_SCHEMA.artist (name, slug) VALUES (:name, :slug) ON CONFLICT (slug) DO NOTHING")
    suspend fun insertIfAbsent(
        name: String,
        slug: String
    ): Int

    /**
     * The rows the MusicBrainz sweep still owes a verdict, among [ids]: never checked, renamed
     * since, or NONE or AMBIGUOUS for longer than [staleSeconds] (#7400). `name_changed_at` moves
     * only on a rename (V062); `updated_at` moves on every write. An EXACT row is never asked
     * again by name, so a hand-set id stays (ADR-031).
     */
    @Query(
        """
        SELECT * FROM $EVENTS_SCHEMA.artist
        WHERE id IN (:ids)
          AND (
            musicbrainz_match = 'UNCHECKED'
            OR name_changed_at > musicbrainz_checked_at
            OR (musicbrainz_match IN ('NONE', 'AMBIGUOUS') AND musicbrainz_checked_at < now() - :staleSeconds * interval '1 second')
          )
        ORDER BY id
        """
    )
    fun findNeedingMusicBrainzLookup(
        ids: Collection<Long>,
        staleSeconds: Long
    ): Flow<ArtistEntity>

    /**
     * The backfill's slice: the rows the sweep has never looked at, oldest first, then the NONE and
     * AMBIGUOUS rows whose verdict is older than [staleSeconds], oldest verdict first (#7400).
     */
    @Query(
        """
        SELECT * FROM $EVENTS_SCHEMA.artist
        WHERE musicbrainz_match = 'UNCHECKED'
           OR (musicbrainz_match IN ('NONE', 'AMBIGUOUS') AND musicbrainz_checked_at < now() - :staleSeconds * interval '1 second')
        ORDER BY musicbrainz_match <> 'UNCHECKED', musicbrainz_checked_at, id
        LIMIT :limit
        """
    )
    fun findMusicBrainzLookupBackfill(
        staleSeconds: Long,
        limit: Int
    ): Flow<ArtistEntity>

    /** How many rows still carry [MusicBrainzMatch.UNCHECKED]; the gauge that shows the backfill draining. */
    @Query("SELECT count(*) FROM $EVENTS_SCHEMA.artist WHERE musicbrainz_match = 'UNCHECKED'")
    suspend fun countUncheckedByMusicBrainz(): Long

    /**
     * The EXACT rows among [ids] whose entity step C still owes a read: never read, matched again
     * since (`musicbrainz_checked_at` moves on a fresh verdict, `musicbrainz_enriched_at` on a
     * read, and the enrichment's own write sets both to one instant), or read longer than
     * [staleSeconds] ago, because MusicBrainz gains links (#7400).
     */
    @Query(
        """
        SELECT * FROM $EVENTS_SCHEMA.artist
        WHERE id IN (:ids)
          AND musicbrainz_match = 'EXACT'
          AND (
            musicbrainz_enriched_at IS NULL
            OR musicbrainz_checked_at > musicbrainz_enriched_at
            OR musicbrainz_enriched_at < now() - :staleSeconds * interval '1 second'
          )
        ORDER BY id
        """
    )
    fun findNeedingMusicBrainzEnrichment(
        ids: Collection<Long>,
        staleSeconds: Long
    ): Flow<ArtistEntity>

    /**
     * The enrichment backfill's slice: the EXACT rows step C never read, oldest first, then the ones
     * it read longer than [staleSeconds] ago, oldest read first (#7400).
     */
    @Query(
        """
        SELECT * FROM $EVENTS_SCHEMA.artist
        WHERE musicbrainz_match = 'EXACT'
          AND (musicbrainz_enriched_at IS NULL OR musicbrainz_enriched_at < now() - :staleSeconds * interval '1 second')
        ORDER BY musicbrainz_enriched_at NULLS FIRST, id
        LIMIT :limit
        """
    )
    fun findMusicBrainzEnrichmentBackfill(
        staleSeconds: Long,
        limit: Int
    ): Flow<ArtistEntity>

    /** How many EXACT rows step C has not read; the gauge that shows its backfill draining. */
    @Query("SELECT count(*) FROM $EVENTS_SCHEMA.artist WHERE musicbrainz_match = 'EXACT' AND musicbrainz_enriched_at IS NULL")
    suspend fun countUnenrichedByMusicBrainz(): Long

    /**
     * Stores one verdict and touches nothing else.
     *
     * Not a `save`, on purpose: `save` writes every column, and the name is never rewritten from a
     * verdict (ADR-031). The id is nulled unless the match is EXACT, which is also what the CHECK
     * constraint of V037 demands.
     *
     * `now()` in SQL, not a timestamp from the JVM: the enrichment compares this column with
     * `musicbrainz_enriched_at`, which [ArtistEnrichmentStore] also writes with the database clock.
     */
    @Modifying
    @Query(
        """
        UPDATE $EVENTS_SCHEMA.artist
        SET musicbrainz_match = :match, musicbrainz_id = :mbid, musicbrainz_checked_at = now()
        WHERE id = :id
        """
    )
    suspend fun storeMusicBrainzVerdict(
        id: Long,
        match: String,
        mbid: String?
    ): Int
}
