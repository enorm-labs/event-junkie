package de.norm.events.festival

import de.norm.events.common.PageResponse
import de.norm.events.slug.SlugGenerator
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.flow.toList
import org.springframework.data.domain.Pageable
import org.springframework.stereotype.Service

/**
 * Festival CRUD for the admin API. The slug is always `SlugGenerator.slugify(name)`. Each save links the
 * events its match terms find ([FestivalLinker]), so a festival added after the import needs no wait.
 */
@Service
class FestivalService(
    private val festivalRepository: FestivalRepository,
    private val eventCounts: FestivalEventCounts,
    private val linker: FestivalLinker
) {
    private val logger = KotlinLogging.logger {}

    suspend fun findAll(pageable: Pageable): PageResponse<FestivalResponse> {
        val festivals = festivalRepository.findAllBy(pageable).toList()
        val counts = eventCounts.of(festivals.mapNotNull { it.id })
        return PageResponse.of(
            festivals.map { FestivalResponse.fromEntity(it, counts[it.id] ?: 0) },
            pageable,
            festivalRepository.count()
        )
    }

    suspend fun findById(id: Long): FestivalResponse = withCount(festivalRepository.findById(id) ?: throw FestivalNotFoundException(id))

    suspend fun create(request: FestivalRequest): FestivalResponse {
        val slug = SlugGenerator.slugify(request.name)
        ensureSlugAvailable(request.name, slug)
        val saved = festivalRepository.save(request.applyTo(base = null, slug = slug))
        logger.info { "Created festival '${saved.name}' with id ${saved.id}" }
        linkMatches(saved)
        return withCount(saved)
    }

    /** Replaces every field of festival [id]. A rename changes the slug. */
    suspend fun update(
        id: Long,
        request: FestivalRequest
    ): FestivalResponse {
        val existing = festivalRepository.findById(id) ?: throw FestivalNotFoundException(id)
        val slug = SlugGenerator.slugify(request.name)
        if (slug != existing.slug) ensureSlugAvailable(request.name, slug)
        val saved = festivalRepository.save(request.applyTo(base = existing, slug = slug))
        logger.info { "Updated festival '${saved.name}' (id=${saved.id})" }
        linkMatches(saved)
        return withCount(saved)
    }

    suspend fun delete(id: Long) {
        if (!festivalRepository.existsById(id)) throw FestivalNotFoundException(id)
        festivalRepository.deleteById(id)
        logger.info { "Deleted festival with id $id" }
    }

    // Not guarded: the save has committed, and a failed link answers 500 so the operator saves again.
    private suspend fun linkMatches(festival: FestivalEntity) {
        if (festival.matchTerms.isEmpty()) return
        val linked = linker.linkAll()
        logger.info { "Linked $linked event(s) by match terms after saving festival '${festival.slug}' (terms=${festival.matchTerms})" }
    }

    private suspend fun withCount(festival: FestivalEntity): FestivalResponse =
        FestivalResponse.fromEntity(festival, festival.id?.let { eventCounts.of(listOf(it))[it] } ?: 0)

    // A clear 409 before the save, rather than the unique constraint's generic one.
    private suspend fun ensureSlugAvailable(
        name: String,
        slug: String
    ) {
        if (festivalRepository.findBySlug(slug) != null) throw DuplicateFestivalSlugException(name, slug)
    }
}
