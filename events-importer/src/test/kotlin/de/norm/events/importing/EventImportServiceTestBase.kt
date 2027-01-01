package de.norm.events.importing

import de.norm.events.artist.ArtistEntity
import de.norm.events.artist.ArtistRepository
import de.norm.events.event.EventArtistEntity
import de.norm.events.event.EventArtistRepository
import de.norm.events.event.EventEntity
import de.norm.events.event.EventPromoterRepository
import de.norm.events.event.EventRepository
import de.norm.events.festival.FestivalLinker
import de.norm.events.genretag.EventGenreTagRepository
import de.norm.events.genretag.GenreTagRepository
import de.norm.events.promoter.PromoterRepository
import de.norm.events.scraper.EventImporter
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.RobotsCheck
import de.norm.events.scraper.RobotsRulesCache
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.venue.VenueEntity
import de.norm.events.venue.VenueProgrammeStore
import de.norm.events.venue.VenueRepository
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.flow.emptyFlow
import org.junit.jupiter.api.BeforeEach
import org.springframework.transaction.reactive.TransactionalOperator
import reactor.core.publisher.Flux
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/**
 * The shared fixture of the [EventImportService] tests: mocked repositories behind a real
 * [EventUpsertService] and [AssociationSyncService], built fresh for each test.
 */
@Suppress("AbstractClassCanBeConcreteClass") // The shared setup for the suites below it; an instance of it alone tests nothing.
abstract class EventImportServiceTestBase {
    protected val eventSourceRepository: EventSourceRepository = mockk(relaxed = true)
    protected val eventRepository: EventRepository = mockk(relaxed = true)
    protected val eventArtistRepository: EventArtistRepository = mockk(relaxed = true)
    protected val eventPromoterRepository: EventPromoterRepository = mockk(relaxed = true)
    protected val eventGenreTagRepository: EventGenreTagRepository = mockk(relaxed = true)
    protected val artistRepository: ArtistRepository = mockk(relaxed = true)

    /** Slug to stubbed artist id, so two different names never resolve to one artist. */
    protected val artistIdsBySlug = mutableMapOf<String, Long>()

    /** Where those ids start. Any value works — distinctness is the point, not the number. */
    protected val firstArtistId = 200L
    protected val promoterRepository: PromoterRepository = mockk(relaxed = true)
    protected val genreTagRepository: GenreTagRepository = mockk(relaxed = true)
    protected val venueRepository: VenueRepository = mockk(relaxed = true)

    protected val cassiopeiaImporter: EventImporter =
        mockk {
            coEvery { eventSource } returns EventSource.CASSIOPEIA
            coEvery { listsWholeProgramme } returns false
            coEvery { fetchesBeyondEntryPage } returns false
        }

    // TransactionalOperator that executes the callback directly.
    protected val transactionalOperator: TransactionalOperator =
        mockk {
            coEvery { execute(any<org.springframework.transaction.reactive.TransactionCallback<Any>>()) } answers {
                val callback = firstArg<org.springframework.transaction.reactive.TransactionCallback<Any>>()
                val reactiveTransaction = mockk<org.springframework.transaction.ReactiveTransaction>(relaxed = true)
                Flux.from(callback.doInTransaction(reactiveTransaction))
            }
        }

    /** Real services backed by mocked repositories — tested indirectly through the import pipeline. */
    protected lateinit var associationSyncService: AssociationSyncService
    protected lateinit var eventUpsertService: EventUpsertService
    protected lateinit var service: EventImportService

    /**
     * A field initialiser rather than `setUp`, which is at detekt's length limit; JUnit builds a
     * fresh instance per method. A real registry, because a relaxed mock would accept a name no
     * dashboard matches.
     */
    protected val registry = SimpleMeterRegistry()
    protected val metrics = ImporterMetrics(registry)

    /**
     * Relaxed: #472's coverage recording is a measurement, owned by `FieldCoverageServiceTest`.
     * What this file asserts is that a coverage failure must not fail an import.
     */
    protected val fieldCoverageService: FieldCoverageService = mockk(relaxed = true)

    /** TranslationRequest runs after the transaction and is gated on a grant no test source holds (#470). */
    protected val descriptionTranslationService: DescriptionTranslationService = mockk(relaxed = true)

    /** Takes the touched artists; the lookups run on its own tick (#2051). */
    protected val artistLookupSweep: ArtistLookupSweep = mockk(relaxed = true)

    /** The enrichment import, stubbed: [EnrichmentSourceIntegrationTest] runs the real one. */
    protected val eventEnrichmentService: EventEnrichmentService = mockk(relaxed = true)

    /** Relaxed: the derivation itself is `VenueProgrammeStoreTest`'s. */
    protected val venueProgrammeStore: VenueProgrammeStore = mockk(relaxed = true)
    protected val festivalLinker: FestivalLinker = mockk(relaxed = true)

    /**
     * Stubbed: the cache would reach the network for a `robots.txt`. [RobotsRulesCacheTest][de.norm.events.scraper.RobotsRulesCacheTest] covers it.
     */
    protected val robotsRulesCache: RobotsRulesCache =
        mockk<RobotsRulesCache>().also {
            coEvery { it.check(any()) } returns
                RobotsCheck(host = "example.com", robotsTxtUrl = null, allowed = true, checkedAt = Instant.EPOCH)
        }

    /** Real, over the mocked repository: the suites assert the transitions through the pipeline. */
    protected val statusService = EventSourceStatusService(eventSourceRepository, metrics, robotsRulesCache)

    protected fun source(
        id: Long = 1L,
        slug: String = "test-source",
        sourceType: String = "CASSIOPEIA",
        venueId: Long = 10L,
        url: String = "https://example.com/events",
        enabled: Boolean = true,
        etag: String? = null,
        lastModified: String? = null,
        lastEventCount: Int? = null,
        collapseStreak: Int? = null,
        unparsedPageStreak: Int? = null,
        // A persisted source always carries a version (NOT NULL DEFAULT 0), and the claim is gated on it.
        version: Long? = 0L
    ) = EventSourceEntity(
        id = id,
        venueId = venueId,
        name = "Test Source",
        slug = slug,
        url = url,
        sourceType = sourceType,
        enabled = enabled,
        etag = etag,
        lastModified = lastModified,
        lastEventCount = lastEventCount,
        collapseStreak = collapseStreak,
        unparsedPageStreak = unparsedPageStreak,
        version = version
    )

    protected fun scrapedEvent(
        title: String = "Test Event",
        eventDate: LocalDate = LocalDate.of(2026, 6, 15),
        sourceId: String = "cassiopeia:test-event",
        sourceUrl: String = "https://example.com/event/test",
        eventType: String = "CONCERT",
        status: String = "SCHEDULED",
        artists: List<ScrapedArtist> = emptyList()
    ) = ScrapedEvent(
        title = title,
        eventDate = eventDate,
        sourceId = sourceId,
        sourceUrl = sourceUrl,
        eventType = eventType,
        status = status,
        artists = artists
    )

    @BeforeEach
    fun setUp() {
        buildServices()
        stubDefaults()
    }

    /** Extracted from `setUp` so it stays under detekt's method-length limit as collaborators are added. */
    private fun buildServices() {
        associationSyncService =
            AssociationSyncService(
                artistSync =
                    ArtistAssociationSync(
                        eventArtistRepository = eventArtistRepository,
                        artistRepository = artistRepository,
                        artistSlugAliasStore = mockk { coEvery { artistIdsBySlug(any()) } returns emptyMap() }
                    ),
                artistLinkSync = ArtistLinkSync(mockk(relaxed = true)),
                promoterSync = PromoterAssociationSync(eventPromoterRepository = eventPromoterRepository, promoterRepository = promoterRepository),
                genreTagSync = GenreTagAssociationSync(eventGenreTagRepository = eventGenreTagRepository, genreTagRepository = genreTagRepository),
                qualityFlagRepository = mockk(relaxed = true),
                genreDerivation = mockk(relaxed = true)
            )

        eventUpsertService =
            EventUpsertService(
                eventRepository = eventRepository,
                associationSyncService = associationSyncService,
                // Pin "today" to the fixtures' event date so the past-event cutoff keeps them.
                clock = Clock.fixed(LocalDate.of(2026, 6, 15).atStartOfDay().toInstant(ZoneOffset.UTC), ZoneOffset.UTC),
                performerTyping = PerformerTyping(mockk(), eventRepository),
                contentStamp = mockk(relaxed = true),
                enrichmentRepository = mockk(relaxed = true),
                featureSync = mockk(relaxed = true),
                changeLog = mockk(relaxed = true),
                actTitleCasing = ActTitleCasing(mockk()),
                slugAliases = mockk(relaxed = true)
            )

        service =
            EventImportService(
                statusService = statusService,
                eventUpsertService = eventUpsertService,
                eventEnrichmentService = eventEnrichmentService,
                eventImporters = listOf(cassiopeiaImporter),
                venueRepository = venueRepository,
                transactionalOperator = transactionalOperator,
                metrics = metrics,
                fieldCoverageService = fieldCoverageService,
                descriptionTranslationService = descriptionTranslationService,
                artistLookupSweep = artistLookupSweep,
                venueProgrammeStore = venueProgrammeStore,
                festivalLinker = festivalLinker,
                maxConcurrency = EventImportService.DEFAULT_MAX_CONCURRENCY
            )
    }

    private fun stubDefaults() {
        // The claim succeeds by default; the relaxed mock would answer 0 and skip every import.
        coEvery { eventSourceRepository.claimForImport(any(), any(), any()) } returns 1

        // Default stubs: empty collections, save returns input with ID
        coEvery { eventRepository.findBySourceIdIn(any()) } returns emptyFlow()
        coEvery { artistRepository.findBySlugIn(any()) } returns emptyFlow()
        coEvery { eventRepository.findByEventSourceIdAndEventDateBetween(any(), any(), any()) } returns emptyFlow()
        coEvery { eventRepository.deleteByIdIn(any()) } returns Unit
        coEvery { eventArtistRepository.findByEventIdIn(any()) } returns emptyFlow()
        coEvery { eventArtistRepository.deleteAllById(any()) } returns Unit

        // Default venue stub — returns a venue with a known slug for event slug generation
        coEvery { venueRepository.findById(any<Long>()) } returns
            VenueEntity(
                id = 10L,
                name = "Test Venue",
                slug = "test-venue"
            )

        coEvery { eventRepository.saveAll(any<Iterable<EventEntity>>()) } answers {
            firstArg<Iterable<EventEntity>>()
                .mapIndexed { index, entity ->
                    entity.copy(id = entity.id ?: (100L + index))
                }.asFlow()
        }
        coEvery { eventSourceRepository.save(any()) } answers {
            firstArg<EventSourceEntity>()
        }
        // Artist resolution uses a conflict-tolerant insert + read-back (not save()).
        coEvery { artistRepository.insertIfAbsent(any(), any()) } returns 1
        // One id per distinct slug, as a real repository gives. A constant modelled two artists sharing
        // one id, which `UNIQUE (event_id, artist_id)` makes impossible, and hid #798.
        artistIdsBySlug.clear()
        coEvery { artistRepository.findBySlug(any()) } answers {
            val slug = firstArg<String>()
            val id = artistIdsBySlug.getOrPut(slug) { firstArtistId + artistIdsBySlug.size }
            ArtistEntity(id = id, name = slug, slug = slug)
        }
        coEvery { eventArtistRepository.saveAll(any<Iterable<EventArtistEntity>>()) } answers {
            firstArg<Iterable<EventArtistEntity>>()
                .mapIndexed { index, entity ->
                    entity.copy(id = (300L + index))
                }.asFlow()
        }
    }
}
