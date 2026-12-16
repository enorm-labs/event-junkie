package de.norm.events.genretag

import kotlinx.coroutines.flow.Flow
import org.springframework.data.repository.kotlin.CoroutineCrudRepository

interface GenreTagRepository : CoroutineCrudRepository<GenreTagEntity, Long> {
    /** Lists all genre tags alphabetically — used to populate the frontend genre filter dropdown. */
    fun findAllByOrderByName(): Flow<GenreTagEntity>
}

interface EventGenreTagRepository : CoroutineCrudRepository<EventGenreTagEntity, Long> {
    fun findByEventIdIn(eventIds: Collection<Long>): Flow<EventGenreTagEntity>

    fun findByEventId(eventId: Long): Flow<EventGenreTagEntity>
}
