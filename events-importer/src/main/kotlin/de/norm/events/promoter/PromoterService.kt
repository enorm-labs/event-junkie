package de.norm.events.promoter

import de.norm.events.common.PageResponse
import de.norm.events.common.pageByName
import de.norm.events.slug.SlugGenerator
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.flow.toList
import org.springframework.data.domain.Pageable
import org.springframework.data.r2dbc.core.R2dbcEntityTemplate
import org.springframework.data.relational.core.query.Criteria
import org.springframework.stereotype.Service

/**
 * Service encapsulating promoter business logic.
 *
 * Slugs are always auto-generated from the promoter name using [SlugGenerator].
 */
@Service
class PromoterService(
    private val promoterRepository: PromoterRepository,
    private val template: R2dbcEntityTemplate
) {
    private val logger = KotlinLogging.logger {}

    /**
     * Lists promoters with pagination and sorting.
     *
     * The total comes from a separate count over the same filter, so a caller can tell one page
     * from the whole table (#810). [reviewed] narrows to the rows a person reviewed, or to the
     * rows nobody looked at yet (#1336); null is the whole table. [name] narrows further to the rows
     * whose name contains it, ignoring case (#2988); null or blank narrows nothing.
     */
    suspend fun findAll(
        pageable: Pageable,
        reviewed: Boolean? = null,
        name: String? = null
    ): PageResponse<PromoterResponse> {
        val term = name?.trim().orEmpty()
        val (rows, total) =
            when {
                term.isNotEmpty() -> template.pageByName(PromoterEntity::class.java, term, pageable, reviewedCriteria(reviewed))
                reviewed == null -> promoterRepository.findAllBy(pageable).toList() to promoterRepository.count()
                reviewed -> promoterRepository.findAllByReviewedAtIsNotNull(pageable).toList() to promoterRepository.countByReviewedAtIsNotNull()
                else -> promoterRepository.findAllByReviewedAtIsNull(pageable).toList() to promoterRepository.countByReviewedAtIsNull()
            }
        return PageResponse.of(rows.map { PromoterResponse.fromDomain(it.toDomain()) }, pageable, total)
    }

    private fun reviewedCriteria(reviewed: Boolean?): Criteria? =
        when (reviewed) {
            null -> null
            true -> Criteria.where("reviewedAt").isNotNull
            false -> Criteria.where("reviewedAt").isNull
        }

    suspend fun findById(id: Long): PromoterResponse =
        PromoterResponse.fromDomain(promoterRepository.findById(id)?.toDomain() ?: throw PromoterNotFoundException(id))

    suspend fun create(request: PromoterRequest): PromoterResponse {
        val slug = SlugGenerator.slugify(request.name)
        ensureSlugAvailable(request.name, slug)

        val promoter = request.applyTo(Promoter(name = request.name, slug = slug), slug)
        val entity = PromoterEntity.fromDomain(promoter)
        val saved = promoterRepository.save(entity)
        logger.info { "Created promoter '${saved.name}' with id ${saved.id}" }
        return PromoterResponse.fromDomain(saved.toDomain())
    }

    /**
     * Replaces all mutable fields of an existing promoter.
     *
     * @throws PromoterNotFoundException if no promoter with the given [id] exists.
     */
    suspend fun update(
        id: Long,
        request: PromoterRequest
    ): PromoterResponse {
        val existing =
            promoterRepository.findById(id)
                ?: throw PromoterNotFoundException(id)

        val slug = SlugGenerator.slugify(request.name)
        // A rename that keeps the slug (a case fix) would conflict with this row itself.
        if (slug != existing.slug) {
            ensureSlugAvailable(request.name, slug)
        }

        val updated = PromoterEntity.fromDomain(request.applyTo(existing.toDomain(), slug))
        val saved = promoterRepository.save(updated)
        logger.info { "Updated promoter '${saved.name}' (id=${saved.id})" }
        return PromoterResponse.fromDomain(saved.toDomain())
    }

    suspend fun delete(id: Long) {
        if (!promoterRepository.existsById(id)) throw PromoterNotFoundException(id)
        // event_promoter rows go by ON DELETE CASCADE.
        promoterRepository.deleteById(id)
        logger.info { "Deleted promoter with id $id" }
    }

    /** Refuses a taken [slug] with a message that names it, which the DB constraint's error does not. */
    private suspend fun ensureSlugAvailable(
        name: String,
        slug: String
    ) {
        if (promoterRepository.findBySlug(slug) != null) {
            throw DuplicatePromoterSlugException(name, slug)
        }
    }
}
