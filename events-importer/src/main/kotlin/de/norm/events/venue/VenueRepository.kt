package de.norm.events.venue

import kotlinx.coroutines.flow.Flow
import org.springframework.data.domain.Pageable
import org.springframework.data.repository.kotlin.CoroutineCrudRepository

interface VenueRepository : CoroutineCrudRepository<VenueEntity, Long> {
    fun findAllBy(pageable: Pageable): Flow<VenueEntity>

    suspend fun findBySlug(slug: String): VenueEntity?
}
