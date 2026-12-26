package de.norm.events.promoter

import kotlinx.coroutines.flow.Flow
import org.springframework.data.repository.kotlin.CoroutineCrudRepository

interface PromoterRepository : CoroutineCrudRepository<PromoterEntity, Long> {
    suspend fun findBySlug(slug: String): PromoterEntity?

    fun findByIdIn(ids: Collection<Long>): Flow<PromoterEntity>
}
