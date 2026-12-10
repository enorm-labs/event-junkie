package de.norm.events.artist

import de.norm.events.EVENTS_SCHEMA
import kotlinx.coroutines.flow.Flow
import org.springframework.data.r2dbc.repository.Modifying
import org.springframework.data.r2dbc.repository.Query
import org.springframework.data.repository.kotlin.CoroutineCrudRepository

/** The queries of the lead translation on `artist.description_alt*` (V344, #1861). */
interface ArtistLeadRepository : CoroutineCrudRepository<ArtistEntity, Long> {
    /**
     * The Wikipedia leads with nothing in the other language, which the lead translation fills (#1861).
     *
     * Only rows the enrichment has read: it looks for the other wiki's own article first, and that article wins. A
     * refused lead is skipped. A lead changes only by an edit, which clears the credit and the refusal with it, so a
     * refusal stands for the lead that is stored.
     */
    @Query(
        """
        SELECT * FROM $EVENTS_SCHEMA.artist
        WHERE description_attribution IS NOT NULL
          AND description_language IN ('de', 'en')
          AND description_alt IS NULL
          AND description_alt_refused_hash IS NULL
          AND musicbrainz_enriched_at IS NOT NULL
        ORDER BY id LIMIT :limit
        """
    )
    fun findLeadsToTranslate(limit: Int): Flow<ArtistEntity>

    /**
     * Stores a machine translation of the lead, with the lead's own credit: a translation of CC BY-SA text is an
     * adaptation under the same licence (#1861). Not a `save`, so an edit made meanwhile is never overwritten. The
     * guard writes nothing when the lead changed or an alt arrived since the read.
     */
    @Modifying
    @Query(
        """
        UPDATE $EVENTS_SCHEMA.artist
        SET description_alt = :text,
            description_alt_language = :language,
            description_alt_origin = 'MACHINE',
            description_alt_attribution = description_attribution,
            description_alt_licence_id = description_licence_id,
            description_alt_source_url = description_source_url,
            description_alt_refused_hash = NULL
        WHERE id = :id AND description = :lead AND description_attribution IS NOT NULL AND description_alt IS NULL
        """
    )
    suspend fun storeTranslatedLead(
        id: Long,
        lead: String,
        text: String,
        language: String
    ): Int

    /** Marks the lead the engine refused, by its hash, so the next tick does not send it again. */
    @Modifying
    @Query("UPDATE $EVENTS_SCHEMA.artist SET description_alt_refused_hash = :hash WHERE id = :id AND description = :lead")
    suspend fun storeRefusedLead(
        id: Long,
        lead: String,
        hash: String
    ): Int
}
