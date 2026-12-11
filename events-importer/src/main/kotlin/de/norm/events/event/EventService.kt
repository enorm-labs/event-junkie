package de.norm.events.event

import de.norm.events.artist.ArtistEntity
import de.norm.events.artist.ArtistNotFoundException
import de.norm.events.artist.ArtistRepository
import de.norm.events.common.PageResponse
import de.norm.events.common.containsIgnoringCase
import de.norm.events.common.pageMatching
import de.norm.events.festival.FestivalNotFoundException
import de.norm.events.festival.FestivalRepository
import de.norm.events.genretag.EventGenreTagEntity
import de.norm.events.genretag.EventGenreTagRepository
import de.norm.events.genretag.GenreTagEntity
import de.norm.events.genretag.GenreTagRepository
import de.norm.events.genretag.normalizeGenre
import de.norm.events.promoter.PromoterEntity
import de.norm.events.promoter.PromoterNotFoundException
import de.norm.events.promoter.PromoterRepository
import de.norm.events.slug.SlugGenerator
import de.norm.events.venue.VenueNotFoundException
import de.norm.events.venue.VenueRepository
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.flow.toList
import org.springframework.data.domain.Pageable
import org.springframework.data.r2dbc.core.R2dbcEntityTemplate
import org.springframework.data.relational.core.query.Criteria
import org.springframework.data.repository.kotlin.CoroutineCrudRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Instant
import java.time.LocalDate

/**
 * Event business logic. Create and update are transactional because they span `event`,
 * `event_artist` and `event_promoter`; slugs come from [SlugGenerator] when not provided.
 */
@Service
@Suppress("LongParameterList") // Constructor injection: one parameter per collaborator; splitting the service hides the wiring.
class EventService(
    private val eventRepository: EventRepository,
    private val eventArtistRepository: EventArtistRepository,
    private val eventPromoterRepository: EventPromoterRepository,
    private val eventGenreTagRepository: EventGenreTagRepository,
    private val genreTagRepository: GenreTagRepository,
    private val venueRepository: VenueRepository,
    private val artistRepository: ArtistRepository,
    private val promoterRepository: PromoterRepository,
    private val festivalRepository: FestivalRepository,
    private val eventPinService: EventPinService,
    private val contentStamp: EventContentStamp,
    private val changeLog: EventChangeLog,
    private val slugAliases: EventSlugAliasStore,
    private val genreDerivation: GenreDerivationService,
    private val savedByHand: List<EventSavedByHand>,
    private val template: R2dbcEntityTemplate
) {
    private val logger = KotlinLogging.logger {}

    /**
     * Lists events with their associations, paged and sorted by [pageable] and narrowed by
     * [filter]. Batch loading: the page of events first, then artists, promoters and genre tags in three
     * more queries, four per page regardless of size.
     */
    @Transactional(readOnly = true)
    suspend fun findAll(
        pageable: Pageable,
        filter: EventListFilter = EventListFilter()
    ): PageResponse<EventResponse> {
        val (entities, total) = pageOf(pageable, filter)
        if (entities.isEmpty()) return PageResponse.of(emptyList(), pageable, total)

        val eventIds = entities.map { it.requiredId() }

        val artistsByEventId = eventArtistRepository.findByEventIdIn(eventIds).toList().groupBy { it.eventId }
        val promotersByEventId = eventPromoterRepository.findByEventIdIn(eventIds).toList().groupBy { it.eventId }
        val genreTagsByEventId = eventGenreTagRepository.findByEventIdIn(eventIds).toList().groupBy { it.eventId }

        val allGenreTagIds =
            genreTagsByEventId.values
                .flatten()
                .map { it.genreTagId }
                .distinct()
        val genreTagNamesById =
            if (allGenreTagIds.isNotEmpty()) {
                genreTagRepository.findAllById(allGenreTagIds).toList().associate { it.requiredId() to it.name }
            } else {
                emptyMap()
            }

        val content =
            entities.map { entity ->
                val artists = artistsByEventId[entity.id]?.map { EventArtistResponse.fromEntity(it) }.orEmpty()
                val promoters = promotersByEventId[entity.id]?.map { it.promoterId }.orEmpty()
                val genreTags = genreTagsByEventId[entity.id]?.mapNotNull { genreTagNamesById[it.genreTagId] }.orEmpty()

                toResponse(entity, artists, promoters, genreTags)
            }
        return PageResponse.of(content, pageable, total)
    }

    /** One page of the events [findAll] narrows to, and the count of all of them. */
    private suspend fun pageOf(
        pageable: Pageable,
        filter: EventListFilter
    ): Pair<List<EventEntity>, Long> {
        // The ids rather than a subquery, because the criteria API has none; one act bills a few hundred events at most.
        val billedIds = filter.artistId?.let { id -> eventArtistRepository.findByArtistId(id).toList().map { it.eventId } }
        val narrowedBy =
            listOfNotNull(
                filter.venueId?.let { Criteria.where("venueId").`is`(it) },
                filter.date?.let { Criteria.where("eventDate").`is`(it) },
                billedIds?.let { Criteria.where("id").`in`(it) },
                filter.title?.takeIf { it.isNotBlank() }?.let { containsIgnoringCase("title", it.trim()) },
                filter.from?.let { Criteria.where("eventDate").greaterThanOrEquals(it) },
                filter.festivalId?.let { Criteria.where("festivalId").`is`(it) },
                Criteria.where("featuredUntil").greaterThan(Instant.now()).takeIf { filter.featured }
            ).reduceOrNull(Criteria::and)
        return when {
            billedIds?.isEmpty() == true -> emptyList<EventEntity>() to 0L
            narrowedBy != null -> template.pageMatching(EventEntity::class.java, narrowedBy, pageable)
            else -> eventRepository.findAllBy(pageable).toList() to eventRepository.count()
        }
    }

    /**
     * Finds a single event by [id], fully assembled with artist and promoter associations.
     *
     * @throws EventNotFoundException if no event with the given [id] exists.
     */
    @Transactional(readOnly = true)
    suspend fun findById(id: Long): EventResponse {
        val entity = eventRepository.findById(id) ?: throw EventNotFoundException(id)
        return toResponse(entity)
    }

    /**
     * Creates a new event with its associations, validating that the venue, artists and promoters
     * exist. The slug is built from date, venue and title.
     *
     * @throws VenueNotFoundException if the referenced venue does not exist.
     * @throws ArtistNotFoundException if any referenced artist does not exist.
     * @throws PromoterNotFoundException if any referenced promoter does not exist.
     * @throws DuplicateEventSlugException if an event of the same date, venue and title is stored.
     */
    @Transactional
    suspend fun create(request: EventRequest): EventResponse {
        request.requireDescriptionFits()
        val venue = venueRepository.findById(request.venueId) ?: throw VenueNotFoundException(request.venueId)
        festivalRepository.ensureFestivalOf(request)
        request.requireRelocationFitsStatus()
        request.requireEndNotBeforeStart()

        val slug = request.slugAt(venue)
        // A clear 409 before the save; `event_slug_key` stays the backstop for a race.
        eventRepository.findBySlug(slug)?.let { throw DuplicateEventSlugException(slug, it.requiredId()) }

        val saved = eventRepository.save(request.toEventEntity(slug).withEndFrom(request))
        val eventId = saved.requiredId()
        // A live slug wins over an alias another event left behind (#5560).
        slugAliases.keep(listOf(saved), emptyMap())

        val artistResponses = saveArtistAssociations(eventId, request.artists)
        val promoterIdResponses = savePromoterAssociations(eventId, request.promoterIds)
        val genreTagNames = saveGenreTagAssociations(eventId, request.genre)
        val derived = genreDerivation.deriveUnlessPinned(saved)
        savedByHand.forEach { it.afterSave(saved) }
        contentStamp.restamp(listOf(saved))

        logger.info { "Created event '${saved.title}' with id $eventId" }
        return toResponse(saved, artistResponses, promoterIdResponses, genreTagNames.takeUnless { derived })
    }

    /**
     * Replaces all fields and associations of an existing event, delete-and-reinsert within one
     * transaction.
     *
     * The lineup is replaced too, but [EventArtistRequest] does not carry `event_artist.title_derived`,
     * `set_start` and `set_end`, so each row takes them from the stored row of the same artist (#3026).
     * An artist new to the lineup gets the defaults; [EventTimetableService] writes the set times.
     *
     * @throws EventNotFoundException if no event with the given [id] exists.
     * @throws VenueNotFoundException if the referenced venue does not exist.
     * @throws ArtistNotFoundException if any referenced artist does not exist.
     * @throws PromoterNotFoundException if any referenced promoter does not exist.
     */
    @Transactional
    suspend fun update(
        id: Long,
        request: EventRequest
    ): EventResponse {
        val existing = eventRepository.findById(id) ?: throw EventNotFoundException(id)
        request.requireDescriptionFits(stored = existing.description)
        val venue = venueRepository.findById(request.venueId) ?: throw VenueNotFoundException(request.venueId)
        festivalRepository.ensureFestivalOf(request)
        request.requireRelocationFitsStatus()
        request.requireEndNotBeforeStart()

        // An edit that keeps date, venue and title keeps the slug, so a sitting keeps the importer's `-HHmm` suffix (#3966).
        val slug =
            if (request.eventDate == existing.eventDate && request.venueId == existing.venueId && request.title == existing.title) {
                existing.slug
            } else {
                request.slugAt(venue)
            }
        // Remap via the shared factory, then keep what the request never owns: identity, audit, and
        // the columns the importer derives (#2249).
        val updated =
            request
                .toEventEntity(slug)
                .keepingDerivedFrom(existing)
                // A body without `featuredUntil` keeps the pick; an explicit null clears it (#1262).
                .let { if (request.featuredUntil == null) it.copy(featuredUntil = existing.featuredUntil) else it }
                // The festival link follows the same rule (#3273).
                .let { if (request.festivalId == null) it.copy(festivalId = existing.festivalId) else it }
                .withRelocationFrom(request, storedStatus = existing.status)
                .withEndFrom(request)
        updated.requireEndTimeNotBeforeStart()
        val pinned = eventPinService.editedFields(id, existing, updated, request)
        val saved = eventRepository.save(updated.copy(pinnedFields = (existing.pinnedFields + pinned.map { it.key }).distinct()))
        // A hand edit moves the page as an import does, so the page says so either way (#2725).
        changeLog.record(listOf(existing to saved))
        // A retitle keeps the old link working (#5560).
        if (slugAliases.keep(listOf(saved), mapOf(id to existing.slug)) > 0) {
            logger.info { "Kept the former slug '${existing.slug}' of event $id as an alias of '${saved.slug}'" }
        }

        // Replace artist associations: delete existing, insert new with the importer-owned columns kept
        val previousLineup = eventArtistRepository.findByEventId(id).toList()
        eventArtistRepository.deleteByEventId(id)
        val artistResponses = saveArtistAssociations(id, request.artists, previousLineup)

        // Replace promoter associations: delete existing, insert new
        eventPromoterRepository.deleteByEventId(id)
        val promoterIdResponses = savePromoterAssociations(id, request.promoterIds)

        // Rewrite the genre tags only when the genre text changes; otherwise the stored ones, derived tags among them, stay (#3957).
        // A null leaves toResponse to read them.
        val genreTagNames =
            if (eventPinService.genreChanged(existing, request)) {
                eventGenreTagRepository.deleteByEventId(id)
                saveGenreTagAssociations(id, request.genre)
            } else {
                null
            }
        val derived = genreDerivation.deriveUnlessPinned(saved)
        savedByHand.forEach { it.afterSave(saved) }
        contentStamp.restamp(listOf(saved))

        logger.info { "Updated event '${saved.title}' (id=$id)" }
        if (pinned.isNotEmpty()) logger.info { "Pinned ${pinned.joinToString { it.key }} on event $id: the importer keeps them" }
        return toResponse(saved, artistResponses, promoterIdResponses, genreTagNames.takeUnless { derived })
    }

    /**
     * Deletes an event and its associations by [id].
     *
     * @throws EventNotFoundException if no event with the given [id] exists.
     */
    @Transactional
    suspend fun delete(id: Long) {
        if (!eventRepository.existsById(id)) throw EventNotFoundException(id)
        // Join table rows are cascade-deleted by the FK constraints.
        eventRepository.deleteById(id)
        logger.info { "Deleted event with id $id" }
    }

    /**
     * Validates that all referenced artists exist, persists the associations with the
     * importer-owned columns of [previousLineup] (see [toEventArtistEntity]), and returns the
     * [EventArtistResponse] list.
     */
    private suspend fun saveArtistAssociations(
        eventId: Long,
        artists: List<EventArtistRequest>,
        previousLineup: List<EventArtistEntity> = emptyList()
    ): List<EventArtistResponse> {
        if (artists.isEmpty()) return emptyList()

        artistRepository.requireAllExist(artists.map { it.artistId }.toSet(), ArtistEntity::requiredId, ::ArtistNotFoundException)

        val entities = pairedSlots(artists.map { it.toEventArtistEntity(eventId, previousLineup) })
        eventArtistRepository.saveAll(entities).toList()

        return entities.map { EventArtistResponse.fromEntity(it) }
    }

    /**
     * Validates that all referenced promoters exist, persists the associations, and returns the
     * promoter IDs.
     */
    private suspend fun savePromoterAssociations(
        eventId: Long,
        promoterIds: List<Long>
    ): List<Long> {
        if (promoterIds.isEmpty()) return emptyList()

        promoterRepository.requireAllExist(promoterIds.toSet(), PromoterEntity::requiredId, ::PromoterNotFoundException)

        val entities =
            promoterIds.map { promoterId ->
                EventPromoterEntity(eventId = eventId, promoterId = promoterId)
            }
        eventPromoterRepository.saveAll(entities).toList()

        return promoterIds
    }

    /**
     * Normalizes the raw genre string into canonical tags with the scraper pipeline's
     * [normalizeGenre], resolves or creates them, and persists the associations.
     *
     * @return the canonical genre tag names for the response.
     */
    private suspend fun saveGenreTagAssociations(
        eventId: Long,
        rawGenre: String?
    ): List<String> {
        val genreNames = normalizeGenre(rawGenre)
        if (genreNames.isEmpty()) return emptyList()

        // Resolves each genre tag individually (N+1), deliberately simpler than
        // GenreTagAssociationSync's batch strategy: the admin API handles one event with 1–5 tags.
        val entities =
            genreNames.map { name ->
                val slug = SlugGenerator.slugify(name)
                val tag =
                    genreTagRepository.findBySlug(slug)
                        ?: genreTagRepository.save(
                            GenreTagEntity(name = name, slug = slug)
                        )
                EventGenreTagEntity(
                    eventId = eventId,
                    genreTagId = tag.requiredId()
                )
            }
        eventGenreTagRepository.saveAll(entities).toList()

        return genreNames
    }

    /**
     * Resolves an [EventEntity]'s associations and delegates to [EventResponse.fromEntity]. When
     * [artistResponses], [promoterIds] and [genreTagNames] are provided, they avoid re-querying
     * within the same transaction.
     */
    private suspend fun toResponse(
        entity: EventEntity,
        artistResponses: List<EventArtistResponse>? = null,
        promoterIds: List<Long>? = null,
        genreTagNames: List<String>? = null
    ): EventResponse {
        val eventId = entity.requiredId()
        val artists =
            artistResponses ?: eventArtistRepository.findByEventId(eventId).toList().map { EventArtistResponse.fromEntity(it) }
        val promoters = promoterIds ?: eventPromoterRepository.findByEventId(eventId).toList().map { it.promoterId }
        val genreTags =
            genreTagNames ?: run {
                val tagAssociations = eventGenreTagRepository.findByEventId(eventId).toList()
                if (tagAssociations.isEmpty()) {
                    emptyList()
                } else {
                    val tagIds = tagAssociations.map { it.genreTagId }
                    genreTagRepository.findAllById(tagIds).toList().map { it.name }
                }
            }

        // Alphabetical, as the BFF answers, so no query plan reorders them (#4381).
        return EventResponse.fromEntity(entity, artists, promoters, genreTags.sortedWith(String.CASE_INSENSITIVE_ORDER))
    }
}

/**
 * The filters of [EventService.findAll], combined with AND. A null one, or a blank [title], does
 * not narrow the list; an unknown venue or artist gives an empty page.
 *
 * @property title a part of the title, in any case.
 * @property from the first `eventDate`: an event over midnight counts on the day it starts.
 * @property festivalId only the events linked to this festival; an unknown one gives an empty page.
 * @property featured only the current picks: `featuredUntil` is set and still ahead. False does not narrow.
 */
data class EventListFilter(
    val venueId: Long? = null,
    val date: LocalDate? = null,
    val artistId: Long? = null,
    val title: String? = null,
    val from: LocalDate? = null,
    val festivalId: Long? = null,
    val featured: Boolean = false
)

/** A 404 for a festival ID that names no festival, before the foreign key refuses it with a 500. */
private suspend fun FestivalRepository.ensureFestivalOf(request: EventRequest) {
    val festivalId = request.festivalId?.orElse(null) ?: return
    if (!existsById(festivalId)) throw FestivalNotFoundException(festivalId)
}

/**
 * Fails with the exception [notFound] builds for the first of [requestedIds] this repository does
 * not hold. One `findAllById` query, so a lineup of ten artists costs one round trip.
 */
private suspend fun <T : Any> CoroutineCrudRepository<T, Long>.requireAllExist(
    requestedIds: Set<Long>,
    idOf: (T) -> Long,
    notFound: (Long) -> RuntimeException
) {
    val missingIds = requestedIds - findAllById(requestedIds).toList().mapTo(mutableSetOf(), idOf)
    if (missingIds.isNotEmpty()) throw notFound(missingIds.first())
}
