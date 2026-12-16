package de.norm.events.event

import de.norm.events.EVENTS_SCHEMA
import kotlinx.coroutines.flow.Flow
import org.springframework.data.r2dbc.repository.Query
import org.springframework.data.repository.kotlin.CoroutineCrudRepository

/**
 * Reactive read repository for [EventEntity]. Dynamic search, calendar and today go through
 * [EventSearchRepository], since every ordered list shares one tiebreak; the derived method here
 * covers the slug lookup.
 */
interface EventRepository : CoroutineCrudRepository<EventEntity, Long> {
    suspend fun findBySlug(slug: String): EventEntity?

    /** Finds the event that [slug] is an alias of: a slug it had before its title, date or venue changed (#5560). */
    @Query(
        "SELECT e.* FROM $EVENTS_SCHEMA.event e " +
            "JOIN $EVENTS_SCHEMA.event_slug_alias alias ON alias.event_id = e.id WHERE alias.slug = :slug"
    )
    suspend fun findByAliasSlug(slug: String): EventEntity?
}

interface EventArtistRepository : CoroutineCrudRepository<EventArtistEntity, Long> {
    fun findByEventId(eventId: Long): Flow<EventArtistEntity>

    fun findByEventIdIn(eventIds: Collection<Long>): Flow<EventArtistEntity>
}

interface EventPromoterRepository : CoroutineCrudRepository<EventPromoterEntity, Long> {
    fun findByEventId(eventId: Long): Flow<EventPromoterEntity>

    fun findByEventIdIn(eventIds: Collection<Long>): Flow<EventPromoterEntity>
}
