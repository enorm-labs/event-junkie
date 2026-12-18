package de.norm.events.event

import de.norm.events.artist.ArtistEntity
import de.norm.events.artist.ArtistRepository
import de.norm.events.artist.ArtistSummaryResponse
import de.norm.events.common.BERLIN
import de.norm.events.common.PageResponse
import de.norm.events.event.EventService.Companion.MAX_CALENDAR_DAYS
import de.norm.events.festival.FestivalRepository
import de.norm.events.festival.FestivalSummaryResponse
import de.norm.events.genretag.EventGenreTagRepository
import de.norm.events.genretag.GenreTagOrigin
import de.norm.events.genretag.GenreTagRepository
import de.norm.events.image.CachedImageGate
import de.norm.events.image.CachedImages
import de.norm.events.licence.SourceLicences
import de.norm.events.promoter.PromoterRepository
import de.norm.events.promoter.PromoterSummaryResponse
import de.norm.events.sourcelicence.SourceLicenceGate
import de.norm.events.venue.NearbyStopRepository
import de.norm.events.venue.VenueRepository
import de.norm.events.venue.VenueSummaryResponse
import de.norm.events.weather.WeatherForecasts
import kotlinx.coroutines.flow.toList
import org.springframework.data.domain.Pageable
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.server.ResponseStatusException
import java.time.Clock
import java.time.Instant
import java.time.LocalDate

/**
 * Read service assembling the public event responses. List/calendar/today responses batch-load
 * venue, artist, promoter and genre tag associations for the whole page, as the importer does.
 */
@Service
@Suppress(
    "LongParameterList", // Constructor injection: one parameter per collaborator; splitting the service hides the wiring.
    "TooManyFunctions" // One read per public shape, over the shared private hydration and licence helpers they all go through.
)
class EventService(
    private val eventRepository: EventRepository,
    private val eventSearchRepository: EventSearchRepository,
    private val eventArtistRepository: EventArtistRepository,
    private val eventPromoterRepository: EventPromoterRepository,
    private val eventGenreTagRepository: EventGenreTagRepository,
    private val venueRepository: VenueRepository,
    private val nearbyStopRepository: NearbyStopRepository,
    private val artistRepository: ArtistRepository,
    private val promoterRepository: PromoterRepository,
    private val genreTagRepository: GenreTagRepository,
    private val eventFeatureRepository: EventFeatureRepository,
    private val sourceLicenceGate: SourceLicenceGate,
    private val cachedImageGate: CachedImageGate,
    private val eventChangeRepository: EventChangeRepository,
    private val clock: Clock,
    private val eventEnrichmentRepository: EventEnrichmentRepository,
    private val postponementRepository: PostponementRepository,
    private val seriesDatesRepository: SeriesDatesRepository,
    private val relocationRepository: RelocationRepository,
    private val festivalRepository: FestivalRepository,
    private val weatherForecasts: WeatherForecasts
) {
    /**
     * Searches events with optional filters and pagination, returning summaries with
     * pagination metadata.
     */
    @Transactional(readOnly = true)
    suspend fun search(
        filter: EventFilter,
        pageable: Pageable,
        countCap: Int? = null
    ): PageResponse<EventSummaryResponse> {
        val page = eventSearchRepository.search(filter, pageable, countCap)
        val events = hydrateOrdered(page.ids)
        return PageResponse.of(summariesFor(events), pageable, page.total)
    }

    /**
     * The event that leads the list's first page for [filter] (#1262): the earliest-starting one an
     * operator features until after now. Null when none matches, and the list stays even.
     */
    @Transactional(readOnly = true)
    suspend fun lead(filter: EventFilter): EventSummaryResponse? =
        eventSearchRepository.firstFeatured(filter, Instant.now(clock))?.let { summariesFor(hydrateOrdered(listOf(it))).firstOrNull() }

    /**
     * Today's events, everything on today including a weekender in its second night (ADR-029).
     * Through the search repository so a night of 23:00 doors gets the same seeded tiebreak as the
     * list (#1380); a derived `OrderByStartTime` left tied rows in heap order.
     */
    @Transactional(readOnly = true)
    suspend fun today(filter: EventFilter = EventFilter()): List<EventSummaryResponse> {
        val ids = eventSearchRepository.searchAll(filter.copy(on = LocalDate.now(clock)))
        return summariesFor(hydrateOrdered(ids))
    }

    /**
     * Events within an inclusive date range, for the calendar view. [filter] carries the same
     * criteria as [search]; its date range is overridden by [from]/[to] from the visible window. A
     * span is in every window it overlaps, drawn as a bar across its days (#1405).
     *
     * @throws ResponseStatusException 400 if the range is inverted or exceeds [MAX_CALENDAR_DAYS].
     */
    @Transactional(readOnly = true)
    suspend fun calendar(
        from: LocalDate,
        to: LocalDate,
        filter: EventFilter = EventFilter()
    ): List<EventSummaryResponse> {
        if (to.isBefore(from)) {
            throw ResponseStatusException(HttpStatus.BAD_REQUEST, "'to' must not be before 'from'")
        }
        if (from.plusDays(MAX_CALENDAR_DAYS) <= to) {
            throw ResponseStatusException(HttpStatus.BAD_REQUEST, "Date range must not exceed $MAX_CALENDAR_DAYS days")
        }
        val ids = eventSearchRepository.searchAll(filter.copy(from = null, runningFrom = from, to = to))
        return summariesFor(hydrateOrdered(ids))
    }

    /**
     * The [limit] events matching [filter] that the importer stored most recently, newest first,
     * for the event feed. [filter] carries no dates, so an event that is over is left out.
     */
    @Transactional(readOnly = true)
    suspend fun newest(
        filter: EventFilter,
        limit: Int
    ): List<NewEvent> {
        val events = hydrateOrdered(eventSearchRepository.newest(filter, limit))
        return summariesFor(events).zip(events) { summary, event ->
            NewEvent(summary, requireNotNull(event.createdAt) { "Event ${event.id} has no created_at, a NOT NULL column" })
        }
    }

    /**
     * The first [limit] events matching [filter] that run on any day from [from] to [to], in the
     * list's order, for the calendar subscription (#2719). [filter] carries no dates of its own.
     */
    @Transactional(readOnly = true)
    suspend fun upcoming(
        filter: EventFilter,
        from: LocalDate,
        to: LocalDate,
        limit: Int
    ): List<CalendarEvent> {
        val events = hydrateOrdered(eventSearchRepository.searchAll(filter.copy(from = null, runningFrom = from, to = to), limit))
        return summariesFor(events).zip(events) { summary, event ->
            CalendarEvent(summary, event.room, requireNotNull(event.updatedAt) { "Event ${event.id} has no updated_at, a NOT NULL column" })
        }
    }

    /**
     * Finds a single event by [slug], fully assembled with venue, lineup, promoters, and genre tags. A slug
     * the event had before a retitle finds it too, so an old link still opens it (#5560). The response
     * carries the event's own slug. A live event wins over an alias with the same slug.
     *
     * @throws EventNotFoundException if no event with the given slug exists.
     */
    @Transactional(readOnly = true)
    suspend fun findBySlug(slug: String): EventDetailResponse {
        // The detail path does not go through hydrateOrdered, so it applies the gate itself; this is
        // the endpoint that renders the description in full.
        val licensed =
            (eventRepository.findBySlug(slug) ?: eventRepository.findByAliasSlug(slug))
                ?.let { withLicenceApplied(listOf(it)).first() }
                ?: throw EventNotFoundException(slug)
        val event = licensed.event
        val eventId = event.requiredId()

        val venue = requireNotNull(venueRepository.findById(event.venueId)) { "Event $eventId references missing venue ${event.venueId}" }

        val artistLinks = eventArtistRepository.findByEventId(eventId).toList().sortedBy { it.billingOrder }
        val artistsById = fetchArtists(artistLinks.map { it.artistId })

        val promoterIds = eventPromoterRepository.findByEventId(eventId).toList().map { it.promoterId }
        val promoterEntities = if (promoterIds.isEmpty()) emptyList() else promoterRepository.findByIdIn(promoterIds).toList()

        val genreTags = genreTagsFor(eventId)

        // One lookup for every image this response carries: an embedded venue or artist summary holds
        // an `imageUrl` too, and leaving those unrewritten hands out a venue's own URL (#833).
        val images =
            cachedImageGate.forUrls(
                listOf(event.imageUrl, venue.imageUrl) + artistsById.values.map { it.imageUrl } + promoterEntities.map { it.imageUrl }
            )
        val venueSummary = VenueSummaryResponse.fromEntity(venue, images.serve(venue.imageUrl, CARD_WIDTH))
        val lineup = lineupFor(artistLinks, artistsById, images)
        val promoters = promoterEntities.map { PromoterSummaryResponse.fromEntity(it, images.serve(it.imageUrl, CARD_WIDTH)) }

        return EventDetailResponse.fromEntity(
            event,
            venueSummary,
            lineup,
            promoters,
            genreTags.names,
            eventFeatureRepository.findByEventId(eventId),
            images.serve(event.imageUrl, DETAIL_WIDTH),
            descriptionWithheld = licensed.descriptionWithheld,
            imageWithheld = licensed.imageWithheld,
            now = Instant.now(clock),
            enrichmentSources = eventEnrichmentRepository.findByEventId(eventId),
            changes = eventChangeRepository.recent(eventId),
            postponedTo = postponementRepository.newDate(event),
            movedTo = relocationRepository.newPlace(event),
            derivedGenreTags = genreTags.derived,
            festival = event.festivalId?.let { festivalRepository.findById(it) }?.let(FestivalSummaryResponse::fromEntity),
            weather = event.weatherAt(venue.venueTypes),
            nearbyStops = nearbyStopRepository.nearest(venue.latitude, venue.longitude),
            series = seriesDatesRepository.forEvent(event, LocalDate.now(clock))
        )
    }

    /**
     * Up to [RELATED_LIMIT] upcoming events like the one at [slug]: of the same kind, with the same
     * artists, promoters, venue, genre tags or a similar title, best match first (#359). Through [summariesFor], so the licence gate and the image
     * rewrite apply as on every list.
     *
     * @throws EventNotFoundException if no event with the given slug exists.
     */
    @Transactional(readOnly = true)
    suspend fun related(slug: String): List<EventSummaryResponse> {
        val event = eventRepository.findBySlug(slug) ?: throw EventNotFoundException(slug)
        val eventId = event.requiredId()
        return summariesFor(hydrateOrdered(eventSearchRepository.related(eventId, event.venueId, event.eventType, event.eventDate, RELATED_LIMIT)))
    }

    /**
     * Re-fetches events by ID, preserving the order of [ids]. Ordering only: the licence gate and
     * the image rewrite live in [summariesFor], because `today` does not come through here.
     */
    private suspend fun hydrateOrdered(ids: List<Long>): List<EventEntity> {
        if (ids.isEmpty()) return emptyList()
        val byId = eventRepository.findAllById(ids).toList().associateBy { it.id }
        return ids.mapNotNull { byId[it] }
    }

    /**
     * Blanks `description` and `imageUrl` on every event whose source prohibits that field, on the
     * entity so the summary and detail mappers cannot diverge. One query for the whole page.
     */
    private suspend fun withLicenceApplied(events: List<EventEntity>): List<LicensedEvent> {
        if (events.isEmpty()) return emptyList()
        val licences = sourceLicenceGate.forSources(events.mapNotNull { it.eventSourceId })
        return events.map { event ->
            val licence = event.eventSourceId?.let { licences[it] } ?: SourceLicences.UNKNOWN_SOURCE
            // Withheld means something was taken away: a prohibited source with no description had nothing
            // removed, and reporting one would point a reader at a venue page with nothing more (#811). The
            // importer stores no prohibited field and records instead that it left one out (#2130). Both halves
            // hold only while the licence still prohibits: a field stored before a new prohibition is removed
            // here, and a flag from before a lifted one says nothing any more.
            val descriptionWithheld = licence.withholdsDescription() && (event.descriptionWithheld || event.description != null)
            val imageWithheld = licence.withholdsImage() && (event.imageWithheld || event.imageUrl != null)
            LicensedEvent(
                // The language and the alt text describe the withheld text, so they go with it.
                event =
                    event.copy(
                        description = if (descriptionWithheld) null else event.description,
                        descriptionLanguage = if (descriptionWithheld) null else event.descriptionLanguage,
                        descriptionAlt = if (descriptionWithheld) null else event.descriptionAlt,
                        descriptionAltLanguage = if (descriptionWithheld) null else event.descriptionAltLanguage,
                        descriptionAltOrigin = if (descriptionWithheld) null else event.descriptionAltOrigin,
                        imageUrl = if (imageWithheld) null else event.imageUrl
                    ),
                descriptionWithheld = descriptionWithheld,
                imageWithheld = imageWithheld
            )
        }
    }

    /**
     * An event as it may be shown, and what the licence took out. The response has to say why a
     * field is absent, because `null` cannot: a description a venue never wrote and one a
     * prohibition removed are the same `null`, 1,072 against 56 on a seeded database (#811).
     */
    private data class LicensedEvent(
        val event: EventEntity,
        val descriptionWithheld: Boolean,
        val imageWithheld: Boolean
    )

    /**
     * Maps a page of events to summaries, batch-loading associations in a fixed number of queries.
     * The choke point every list endpoint goes through, so the licence gate and the image rewrite
     * are applied here and a new endpoint inherits both. The image step runs after the gate: a
     * prohibited image has had its URL blanked already.
     */
    private suspend fun summariesFor(unlicensed: List<EventEntity>): List<EventSummaryResponse> {
        if (unlicensed.isEmpty()) return emptyList()
        val licensed = withLicenceApplied(unlicensed)
        val events = licensed.map { it.event }
        val eventIds = events.map { it.requiredId() }

        val venuesById = venueRepository.findByIdIn(events.map { it.venueId }.distinct()).toList().associateBy { it.id }
        // The embedded venue summary carries an `imageUrl` of its own (#833).
        val images = cachedImageGate.forUrls(events.map { it.imageUrl } + venuesById.values.map { it.imageUrl })

        val artistLinks = eventArtistRepository.findByEventIdIn(eventIds).toList()
        val artistsById = fetchArtists(artistLinks.map { it.artistId })
        val artistLinksByEvent = artistLinks.groupBy { it.eventId }

        val genreLinks = eventGenreTagRepository.findByEventIdIn(eventIds).toList()
        val genreNamesById =
            genreLinks.map { it.genreTagId }.distinct().let { tagIds ->
                if (tagIds.isEmpty()) emptyMap() else genreTagRepository.findAllById(tagIds).toList().associate { it.requiredId() to it.name }
            }
        val genreLinksByEvent = genreLinks.groupBy { it.eventId }

        val festivalIds = events.mapNotNull { it.festivalId }.distinct()
        val festivalsById =
            if (festivalIds.isEmpty()) emptyMap() else festivalRepository.findByIdIn(festivalIds).toList().associateBy { it.id }
        val now = Instant.now(clock)

        return licensed.map { licensedEvent ->
            val event = licensedEvent.event
            val venue =
                requireNotNull(venuesById[event.venueId]) { "Event ${event.id} references missing venue ${event.venueId}" }
            val artistNames =
                artistLinksByEvent[event.id].orEmpty().sortedBy { it.billingOrder }.mapNotNull { artistsById[it.artistId]?.name }
            val genreTags = genreLinksByEvent[event.id].orEmpty().mapNotNull { genreNamesById[it.genreTagId] }.inResponseOrder()
            EventSummaryResponse.fromEntity(
                event,
                VenueSummaryResponse.fromEntity(venue, images.serve(venue.imageUrl, CARD_WIDTH)),
                artistNames,
                genreTags,
                images.serve(event.imageUrl, POSTER_WIDTH),
                imageWithheld = licensedEvent.imageWithheld,
                now = now,
                festival = event.festivalId?.let { festivalsById[it] }?.let(FestivalSummaryResponse::fromEntity),
                // A query per relocated event only: two dozen at most across the whole programme.
                movedTo = relocationRepository.newPlace(event),
                weather = event.weatherAt(venue.venueTypes)
            )
        }
    }

    private fun EventEntity.weatherAt(venueTypes: List<String>) = weatherForecasts.forStart(venueTypes, eventDate, startTime, doorsTime)

    private suspend fun fetchArtists(artistIds: List<Long>): Map<Long?, ArtistEntity> {
        val distinct = artistIds.distinct()
        return if (distinct.isEmpty()) emptyMap() else artistRepository.findByIdIn(distinct).toList().associateBy { it.id }
    }

    /** The genre tags linked to one event, for the detail response. The list path batch-loads its own in [summariesFor]. */
    private suspend fun genreTagsFor(eventId: Long): EventGenreTags {
        val links = eventGenreTagRepository.findByEventId(eventId).toList()
        val tagsById =
            if (links.isEmpty()) emptyMap() else genreTagRepository.findAllById(links.map { it.genreTagId }).toList().associateBy { it.requiredId() }
        return EventGenreTags(
            names = tagsById.values.map { it.name }.inResponseOrder(),
            derived =
                links
                    .filter { it.origin != GenreTagOrigin.SOURCE.name }
                    .mapNotNull { link -> tagsById[link.genreTagId]?.let { it.name to GenreTagOrigin.valueOf(link.origin) } }
                    .toMap()
        )
    }

    /** Alphabetical, so a card and the event page agree and no query plan reorders them (#4381); the poster takes its first family. */
    private fun List<String>.inResponseOrder(): List<String> = sortedWith(String.CASE_INSENSITIVE_ORDER)

    /** Every tag name on an event, and the subset a derivation produced rather than the source (ADR-047), by name. */
    private data class EventGenreTags(
        val names: List<String>,
        val derived: Map<String, GenreTagOrigin>
    )

    /** The lineup entries of [artistLinks], in the order given, skipping a link whose artist row is missing. */
    private fun lineupFor(
        artistLinks: List<EventArtistEntity>,
        artistsById: Map<Long?, ArtistEntity>,
        images: CachedImages
    ): List<LineupEntryResponse> =
        artistLinks.mapNotNull { link ->
            artistsById[link.artistId]?.let { artist ->
                LineupEntryResponse(
                    artist = ArtistSummaryResponse.fromEntity(artist, images.serve(artist.imageUrl, CARD_WIDTH)),
                    role = ArtistRole.parseOrDefault(link.role),
                    billingOrder = link.billingOrder,
                    stage = link.stage,
                    setStart = link.setStart?.atZone(BERLIN)?.toOffsetDateTime(),
                    setEnd = link.setEnd?.atZone(BERLIN)?.toOffsetDateTime(),
                    slot = link.slot,
                    slotJoin = link.slotJoin?.let(SlotJoin::valueOf)
                )
            }
        }

    companion object {
        /** Maximum span (inclusive) the calendar endpoint will return in a single request. */
        private const val MAX_CALENDAR_DAYS = 92L

        /** How many related events an event page shows: two rows of its two-column card grid. */
        private const val RELATED_LIMIT = 4

        /**
         * How wide each image is drawn, in CSS pixels, which decides the derivatives offered: a card
         * draws its poster at about 474 px in the two-column grid, so [POSTER_WIDTH] is offered 512 and
         * 768; `BaseDetailView` draws thumbnails at 96 px; `EventDetailView` draws the image at 704 px
         * (#804). CSS pixels, not file widths: the device pixel ratio is the browser's to apply to the
         * `srcset`, and a number with a ratio baked in would multiply it twice.
         */
        private const val POSTER_WIDTH = 480
        private const val CARD_WIDTH = 96
        private const val DETAIL_WIDTH = 704
    }
}

/** An event as the feed lists it: its summary, and when the importer first stored it. */
data class NewEvent(
    val summary: EventSummaryResponse,
    val firstSeenAt: Instant
)

/**
 * An event as the calendar subscription lists it: its summary, the room the summary leaves out, and
 * when the importer last changed it, which a calendar client reads as the entry's revision.
 */
data class CalendarEvent(
    val summary: EventSummaryResponse,
    val room: String?,
    val lastModified: Instant
)
