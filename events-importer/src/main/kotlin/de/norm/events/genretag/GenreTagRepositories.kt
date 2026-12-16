package de.norm.events.genretag

import de.norm.events.EVENTS_SCHEMA
import kotlinx.coroutines.flow.Flow
import org.springframework.data.domain.Pageable
import org.springframework.data.r2dbc.repository.Modifying
import org.springframework.data.r2dbc.repository.Query
import org.springframework.data.repository.kotlin.CoroutineCrudRepository

interface GenreTagRepository : CoroutineCrudRepository<GenreTagEntity, Long> {
    fun findAllBy(pageable: Pageable): Flow<GenreTagEntity>

    suspend fun findBySlug(slug: String): GenreTagEntity?

    fun findBySlugIn(slugs: Collection<String>): Flow<GenreTagEntity>

    /**
     * Inserts a genre tag only if its [slug] is not already taken, returning the number of rows
     * inserted (`1` if created, `0` if it already existed).
     *
     * `ON CONFLICT DO NOTHING` makes a duplicate slug a no-op instead of raising, so a concurrent
     * import inserting the same tag first does not abort the caller's transaction.
     * `created_at`/`updated_at` fall back to their `DEFAULT now()`.
     */
    @Modifying
    @Query(
        "INSERT INTO $EVENTS_SCHEMA.genre_tag (name, slug, family) VALUES (:name, :slug, :family) ON CONFLICT (slug) DO NOTHING"
    )
    suspend fun insertIfAbsent(
        name: String,
        slug: String,
        family: String?
    ): Int

    /** Sets the family of the tag with this [id], returning the number of rows changed. */
    @Modifying
    @Query("UPDATE $EVENTS_SCHEMA.genre_tag SET family = :family, updated_at = now() WHERE id = :id")
    suspend fun updateFamily(
        id: Long,
        family: String?
    ): Int
}

interface EventGenreTagRepository : CoroutineCrudRepository<EventGenreTagEntity, Long> {
    fun findByEventId(eventId: Long): Flow<EventGenreTagEntity>

    fun findByEventIdIn(eventIds: Collection<Long>): Flow<EventGenreTagEntity>

    suspend fun deleteByEventId(eventId: Long)
}
