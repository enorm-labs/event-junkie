package de.norm.events.importing

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import de.norm.events.artist.ArtistEntity
import de.norm.events.artist.ArtistRepository
import de.norm.events.event.ArtistRole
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
import de.norm.events.scraper.HttpFetchException
import de.norm.events.scraper.ImportResult
import de.norm.events.scraper.RobotsCheck
import de.norm.events.scraper.RobotsRulesCache
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.venue.VenueEntity
import de.norm.events.venue.VenueProgrammeStore
import de.norm.events.venue.VenueRepository
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.ints.shouldBeLessThanOrEqual
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.coVerifyOrder
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import org.springframework.dao.OptimisticLockingFailureException
import org.springframework.transaction.reactive.TransactionalOperator
import reactor.core.publisher.Flux
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.concurrent.atomic.AtomicInteger

/**
 * Unit tests for [EventImportService] with mocked dependencies; persistence goes through a real
 * [EventUpsertService] and [AssociationSyncService] over mocked repositories.
 */
class EventImportServiceTest {
    private val eventSourceRepository: EventSourceRepository = mockk(relaxed = true)
    private val eventRepository: EventRepository = mockk(relaxed = true)
    private val eventArtistRepository: EventArtistRepository = mockk(relaxed = true)
    private val eventPromoterRepository: EventPromoterRepository = mockk(relaxed = true)
    private val eventGenreTagRepository: EventGenreTagRepository = mockk(relaxed = true)
    private val artistRepository: ArtistRepository = mockk(relaxed = true)

    /** Slug to stubbed artist id, so two different names never resolve to one artist. */
    private val artistIdsBySlug = mutableMapOf<String, Long>()

    /** Where those ids start. Any value works — distinctness is the point, not the number. */
    private val firstArtistId = 200L
    private val promoterRepository: PromoterRepository = mockk(relaxed = true)
    private val genreTagRepository: GenreTagRepository = mockk(relaxed = true)
    private val venueRepository: VenueRepository = mockk(relaxed = true)

    private val cassiopeiaImporter: EventImporter =
        mockk {
            coEvery { eventSource } returns EventSource.CASSIOPEIA
            coEvery { listsWholeProgramme } returns false
            coEvery { fetchesBeyondEntryPage } returns false
        }

    // TransactionalOperator that executes the callback directly.
    private val transactionalOperator: TransactionalOperator =
        mockk {
            coEvery { execute(any<org.springframework.transaction.reactive.TransactionCallback<Any>>()) } answers {
                val callback = firstArg<org.springframework.transaction.reactive.TransactionCallback<Any>>()
                val reactiveTransaction = mockk<org.springframework.transaction.ReactiveTransaction>(relaxed = true)
                Flux.from(callback.doInTransaction(reactiveTransaction))
            }
        }

    /** Real services backed by mocked repositories — tested indirectly through the import pipeline. */
    private lateinit var associationSyncService: AssociationSyncService
    private lateinit var eventUpsertService: EventUpsertService
    private lateinit var service: EventImportService

    /**
     * A field initialiser rather than `setUp`, which is at detekt's length limit; JUnit builds a
     * fresh instance per method. A real registry, because a relaxed mock would accept a name no
     * dashboard matches.
     */
    private val registry = SimpleMeterRegistry()
    private val metrics = ImporterMetrics(registry)

    /**
     * Relaxed: #472's coverage recording is a measurement, owned by `FieldCoverageServiceTest`.
     * What this file asserts is that a coverage failure must not fail an import.
     */
    private val fieldCoverageService: FieldCoverageService = mockk(relaxed = true)

    /** TranslationRequest runs after the transaction and is gated on a grant no test source holds (#470). */
    private val descriptionTranslationService: DescriptionTranslationService = mockk(relaxed = true)

    /** Takes the touched artists; the lookups run on its own tick (#2051). */
    private val artistLookupSweep: ArtistLookupSweep = mockk(relaxed = true)

    /** The enrichment import, stubbed: [EnrichmentSourceIntegrationTest] runs the real one. */
    private val eventEnrichmentService: EventEnrichmentService = mockk(relaxed = true)

    /** Relaxed: the derivation itself is `VenueProgrammeStoreTest`'s. */
    private val venueProgrammeStore: VenueProgrammeStore = mockk(relaxed = true)
    private val festivalLinker: FestivalLinker = mockk(relaxed = true)

    /**
     * Stubbed: the cache would reach the network for a `robots.txt`. [RobotsRulesCacheTest] covers it.
     */
    private val robotsRulesCache: RobotsRulesCache =
        mockk<RobotsRulesCache>().also {
            coEvery { it.check(any()) } returns
                RobotsCheck(host = "example.com", robotsTxtUrl = null, allowed = true, checkedAt = Instant.EPOCH)
        }

    /** Reusable event source entity with sensible defaults. */
    private fun source(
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
        version = version
    )

    /** Creates a minimal [ScrapedEvent] for testing. */
    private fun scrapedEvent(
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
                eventSourceRepository = eventSourceRepository,
                eventUpsertService = eventUpsertService,
                eventEnrichmentService = eventEnrichmentService,
                eventImporters = listOf(cassiopeiaImporter),
                venueRepository = venueRepository,
                transactionalOperator = transactionalOperator,
                metrics = metrics,
                fieldCoverageService = fieldCoverageService,
                descriptionTranslationService = descriptionTranslationService,
                artistLookupSweep = artistLookupSweep,
                robotsRulesCache = robotsRulesCache,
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

    @Nested
    inner class ImportFromSource {
        @Test
        fun `successful import creates events and returns result`() =
            runTest {
                val src = source()
                val events = listOf(scrapedEvent(title = "Show A", sourceId = "cassiopeia:show-a"))

                coEvery { cassiopeiaImporter.importEvents(src.url, src.etag, src.lastModified) } returns
                    ImportResult.Success(events = events, etag = "\"new-etag\"", lastModified = "Wed, 01 Jan 2026 00:00:00 GMT")

                val result = service.importFromSource(src)

                result.imported shouldBe true
                result.eventCount shouldBe 1
                result.sourceSlug shouldBe "test-source"
                result.error shouldBe null
            }

        @Test
        fun `re-derives the venue's programme after the commit, and a failure there does not fail the import`() =
            runTest {
                val src = source()
                coEvery { cassiopeiaImporter.importEvents(any(), any(), any()) } returns
                    ImportResult.Success(events = listOf(scrapedEvent(title = "Show A", sourceId = "cassiopeia:show-a")), etag = null, lastModified = null)
                coEvery { venueProgrammeStore.refresh(any(), any(), any()) } throws IllegalStateException("database gone")

                val result = service.importFromSource(src)

                result.imported shouldBe true
                coVerify { venueProgrammeStore.refresh(src.venueId, any(), any()) }
            }

        @Test
        fun `links the run's events to festivals after the commit, and a failure there does not fail the import`() =
            runTest {
                val src = source()
                coEvery { cassiopeiaImporter.importEvents(any(), any(), any()) } returns
                    ImportResult.Success(events = listOf(scrapedEvent(title = "CTM 2027: Show", sourceId = "cassiopeia:ctm")), etag = null, lastModified = null)
                coEvery { festivalLinker.linkSource(any()) } throws IllegalStateException("database gone")

                val result = service.importFromSource(src)

                result.imported shouldBe true
                coVerify { festivalLinker.linkSource(src.id!!) }
            }

        @Test
        fun `stores a source's house genre on a music event that names none, before coverage is measured`() =
            runTest {
                val src = source(sourceType = "TRESOR")
                coEvery { cassiopeiaImporter.eventSource } returns EventSource.TRESOR
                val events =
                    listOf(
                        scrapedEvent(title = "Klubnacht", sourceId = "tresor:klubnacht", eventType = "PARTY"),
                        scrapedEvent(title = "Film", sourceId = "tresor:film", eventType = "SCREENING"),
                        scrapedEvent(title = "Dub Night", sourceId = "tresor:dub", eventType = "PARTY").copy(genre = "Dub")
                    )
                coEvery { cassiopeiaImporter.importEvents(any(), any(), any()) } returns
                    ImportResult.Success(events = events, etag = null, lastModified = null)

                service.importFromSource(src)

                val genres = mapOf("tresor:klubnacht" to "Techno", "tresor:film" to null, "tresor:dub" to "Dub")
                val recorded = slot<Collection<ScrapedEvent>>()
                coVerify { fieldCoverageService.record(any(), capture(recorded)) }
                recorded.captured.associate { it.sourceId to it.genre } shouldBe genres
                coVerify {
                    eventRepository.saveAll(match<Iterable<EventEntity>> { entities -> entities.associate { it.sourceId to it.genre } == genres })
                }
            }

        @Test
        fun `NotModified result returns imported=false`() =
            runTest {
                val src = source(etag = "\"old-etag\"")

                coEvery { cassiopeiaImporter.importEvents(src.url, src.etag, src.lastModified) } returns
                    ImportResult.NotModified

                val result = service.importFromSource(src)

                result.imported shouldBe false
                result.eventCount shouldBe 0
                result.error shouldBe null
            }

        @Test
        fun `a forced run fetches without the cached validators and stores the new ones`() =
            runTest {
                val src = source(etag = "\"old-etag\"", lastModified = "Mon, 31 Aug 2026 20:43:18 GMT")

                coEvery { cassiopeiaImporter.importEvents(src.url, null, null) } returns
                    ImportResult.Success(events = emptyList(), etag = "\"new-etag\"", lastModified = null)

                val result = service.importFromSource(src, force = true)

                result.imported shouldBe true
                coVerify(exactly = 0) { cassiopeiaImporter.importEvents(any(), "\"old-etag\"", any()) }
                // The following run is conditional again: the forced fetch's validators are stored like any other.
                coVerify {
                    eventSourceRepository.save(match { it.status == ImportStatus.SUCCESS.name && it.etag == "\"new-etag\"" && it.lastModified == null })
                }
            }

        @Test
        fun `an importer that fetches past its entry page never sends or keeps a validator`() =
            runTest {
                coEvery { cassiopeiaImporter.fetchesBeyondEntryPage } returns true
                val src = source(etag = "\"old-etag\"", lastModified = "Mon, 31 Aug 2026 20:43:18 GMT")

                coEvery { cassiopeiaImporter.importEvents(src.url, null, null) } returns
                    ImportResult.Success(events = emptyList(), etag = "\"new-etag\"", lastModified = "Tue, 29 Sep 2026 08:00:00 GMT")

                service.importFromSource(src).imported shouldBe true

                coVerify(exactly = 0) { cassiopeiaImporter.importEvents(any(), "\"old-etag\"", any()) }
                // A stored validator would be sent again by nothing, and would read as one that works.
                coVerify {
                    eventSourceRepository.save(match { it.status == ImportStatus.SUCCESS.name && it.etag == null && it.lastModified == null })
                }
            }

        @Test
        fun `unknown source type records misconfiguration and returns error`() =
            runTest {
                val src = source(sourceType = "NONEXISTENT")

                val result = service.importFromSource(src)

                result.imported shouldBe false
                result.error shouldBe "Unknown source type 'NONEXISTENT'"

                // Should mark the source as MISCONFIGURED (not FAILED) — config errors don't consume retry budget
                coVerify {
                    eventSourceRepository.save(match { it.status == ImportStatus.MISCONFIGURED.name && it.retryCount == 0 })
                }
            }

        @Test
        fun `no importer registered records misconfiguration`() =
            runTest {
                val emptyService =
                    EventImportService(
                        eventSourceRepository = eventSourceRepository,
                        eventUpsertService = eventUpsertService,
                        eventEnrichmentService = eventEnrichmentService,
                        eventImporters = emptyList(),
                        venueRepository = venueRepository,
                        transactionalOperator = transactionalOperator,
                        metrics = metrics,
                        fieldCoverageService = fieldCoverageService,
                        descriptionTranslationService = descriptionTranslationService,
                        artistLookupSweep = artistLookupSweep,
                        robotsRulesCache = robotsRulesCache,
                        venueProgrammeStore = venueProgrammeStore,
                        festivalLinker = festivalLinker,
                        maxConcurrency = EventImportService.DEFAULT_MAX_CONCURRENCY
                    )

                val src = source()
                val result = emptyService.importFromSource(src)

                result.imported shouldBe false
                result.error shouldBe "No importer registered for source type 'CASSIOPEIA'"

                // Should mark as MISCONFIGURED (not FAILED) — missing importer is a config issue
                coVerify {
                    eventSourceRepository.save(match { it.status == ImportStatus.MISCONFIGURED.name && it.retryCount == 0 })
                }
            }

        @Test
        fun `exception during import records failure`() =
            runTest {
                val src = source()
                coEvery { cassiopeiaImporter.importEvents(any(), any(), any()) } throws
                    RuntimeException("Network timeout")

                val result = service.importFromSource(src)

                result.imported shouldBe false
                result.error shouldBe "Network timeout"

                coVerify {
                    eventSourceRepository.save(match { it.status == ImportStatus.FAILED.name })
                }
            }

        /**
         * `yield` in the save stands for R2DBC, which checks for cancellation before it writes: a
         * save that never suspends would pass without the fix (#2286).
         */
        @Test
        fun `a run cancelled mid-import is closed as FAILED with its error, and the cancellation propagates`() =
            runTest {
                val importing = CompletableDeferred<Unit>()
                coEvery { cassiopeiaImporter.importEvents(any(), any(), any()) } coAnswers {
                    importing.complete(Unit)
                    awaitCancellation()
                }
                // MockK records a call whose answer throws, so only a save that got past `yield` counts.
                val written = mutableListOf<EventSourceEntity>()
                coEvery { eventSourceRepository.save(any()) } coAnswers {
                    yield()
                    firstArg<EventSourceEntity>().also { saved -> written += saved }
                }

                val run = launch { service.importFromSource(source()) }
                importing.await()
                run.cancel(CancellationException("Job was cancelled"))
                run.join()

                run.isCancelled shouldBe true
                written.map { it.status to it.lastError } shouldBe listOf(ImportStatus.FAILED.name to "Job was cancelled")
            }

        @Test
        fun `a cancellation thrown inside the import while the run is active is an ordinary failure`() =
            runTest {
                coEvery { cassiopeiaImporter.importEvents(any(), any(), any()) } throws CancellationException("detail fetch cancelled")

                val result = service.importFromSource(source())

                result.error shouldBe "detail fetch cancelled"
                coVerify { eventSourceRepository.save(match { it.status == ImportStatus.FAILED.name }) }
            }

        @Test
        fun `source without persisted id throws IllegalArgumentException`() =
            runTest {
                val src = source().copy(id = null)

                val ex =
                    shouldThrow<IllegalArgumentException> {
                        service.importFromSource(src)
                    }
                ex.message shouldBe "Event source must be persisted (have a non-null id) before importing"
            }

        @Test
        fun `claims the source as RUNNING before importing it`() =
            runTest {
                val src = source()
                coEvery { cassiopeiaImporter.importEvents(any(), any(), any()) } returns
                    ImportResult.Success(events = emptyList(), etag = null, lastModified = null)

                service.importFromSource(src)

                // The RUNNING transition is a conditional UPDATE gated on the version read, a compare-and-swap.
                coVerify { eventSourceRepository.claimForImport(1L, 0L, any()) }
            }

        @Test
        fun `skips the import when the source is already claimed by another run`() =
            runTest {
                val src = source()
                coEvery { eventSourceRepository.claimForImport(any(), any(), any()) } returns 0

                val result = service.importFromSource(src)

                result.imported shouldBe false
                result.eventCount shouldBe 0
                result.error shouldBe null
                // The losing run must not scrape, upsert, or touch the source's status.
                coVerify(exactly = 0) { cassiopeiaImporter.importEvents(any(), any(), any()) }
                coVerify(exactly = 0) { eventSourceRepository.save(any()) }
                coVerify(exactly = 0) { eventRepository.saveAll(any<Iterable<EventEntity>>()) }
            }

        @Test
        fun `skips the import when the source was imported after this run read it`() =
            runTest {
                // A tick reads a source while IDLE, waits on the semaphore, and a manual trigger imports it
                // meanwhile: the row is back at SUCCESS, the version has moved, and the UPDATE matches no row.
                val staleSource = source(version = 0L)
                coEvery { eventSourceRepository.claimForImport(1L, 0L, any()) } returns 0

                val result = service.importFromSource(staleSource)

                result.imported shouldBe false
                result.eventCount shouldBe 0
                result.error shouldBe null
                coVerify(exactly = 0) { cassiopeiaImporter.importEvents(any(), any(), any()) }
                coVerify(exactly = 0) { eventSourceRepository.save(any()) }
            }

        @Test
        fun `closes the import at the version the claim wrote`() =
            runTest {
                // The claim increments the version only when the row still matched, so the closing save carries
                // that exact value.
                val src = source(version = 7L)
                coEvery { cassiopeiaImporter.importEvents(any(), any(), any()) } returns
                    ImportResult.Success(events = emptyList(), etag = null, lastModified = null)

                service.importFromSource(src)

                coVerify { eventSourceRepository.claimForImport(1L, 7L, any()) }
                coVerify { eventSourceRepository.save(match { it.version == 8L && it.status == ImportStatus.SUCCESS.name }) }
                coVerify(exactly = 0) { eventSourceRepository.findById(any<Long>()) }
            }

        @Test
        fun `marks source as SUCCESS after successful import`() =
            runTest {
                val src = source()
                coEvery { cassiopeiaImporter.importEvents(any(), any(), any()) } returns
                    ImportResult.Success(
                        events = listOf(scrapedEvent()),
                        etag = "\"new-etag\"",
                        lastModified = null
                    )

                service.importFromSource(src)

                coVerify {
                    eventSourceRepository.save(match { it.status == ImportStatus.SUCCESS.name && it.lastEventCount == 1 })
                }
            }

        @Test
        fun `a successful run queues its touched artists for the lookup tick after the closing save`() =
            runTest {
                val src = source()
                coEvery { cassiopeiaImporter.importEvents(any(), any(), any()) } returns
                    ImportResult.Success(events = listOf(scrapedEvent()), etag = null, lastModified = null)

                service.importFromSource(src).imported shouldBe true

                coVerifyOrder {
                    eventSourceRepository.save(match { it.status == ImportStatus.SUCCESS.name })
                    artistLookupSweep.queue(any())
                }
            }

        @Test
        fun `an enrichment source fills instead of upserting, and its run is counted by what became of its events`() =
            runTest {
                val src = source(slug = "puschen").copy(role = SourceRole.ENRICHMENT.name)
                val events = listOf(scrapedEvent(title = "Show A", sourceId = "puschen:show-a"))
                coEvery { cassiopeiaImporter.importEvents(any(), any(), any()) } returns ImportResult.Success(events = events, etag = null, lastModified = null)
                coEvery { eventEnrichmentService.enrich(any(), any(), any(), any(), any()) } returns
                    EnrichmentOutcome(matched = 1, unmatched = 2, ambiguous = 0, fieldsFilled = 3, touchedArtistIds = setOf(7L))

                val result = service.importFromSource(src)

                result.imported shouldBe true
                result.eventCount shouldBe 1
                coVerify { eventEnrichmentService.enrich(any(), src.venueId, any(), 1L, any()) }
                coVerify(exactly = 0) { eventRepository.saveAll(any<List<EventEntity>>()) }
                coVerify(exactly = 0) { eventRepository.deleteByIdIn(any()) }
                coVerify { artistLookupSweep.queue(setOf(7L)) }
                coVerify { eventSourceRepository.save(match { it.status == ImportStatus.SUCCESS.name && it.lastEventCount == 1 }) }
                registry
                    .find("importer.enrichment.events")
                    .tags("source", "puschen", "outcome", "unmatched")
                    .counter()
                    ?.count() shouldBe 2.0
                registry
                    .find("importer.enrichment.events")
                    .tags("source", "puschen", "outcome", "matched")
                    .counter()
                    ?.count() shouldBe 1.0
                registry
                    .find("importer.enrichment.events")
                    .tags("source", "puschen", "outcome", "ambiguous")
                    .counter()
                    .shouldBeNull()
                registry
                    .find("importer.enrichment.fields_filled")
                    .tags("source", "puschen")
                    .counter()
                    ?.count() shouldBe 3.0
            }
    }

    /**
     * The meters the pipeline emits (#415): a scraper does not fail loudly, and one of these series
     * is the only thing that notices. The tests assert which outcome each path produces, because
     * not-modified, skipped-because-claimed and misconfigured all return `imported=false,
     * eventCount=0`.
     */
    @Nested
    inner class Metrics {
        private fun outcomeCount(
            slug: String,
            outcome: String
        ) = registry
            .find("importer.run.outcome")
            .tags("source", slug, "outcome", outcome)
            .counter()
            ?.count() ?: 0.0

        @Test
        fun `a successful import is tagged success and records a duration`() =
            runTest {
                val src = source()
                coEvery { cassiopeiaImporter.importEvents(any(), any(), any()) } returns
                    ImportResult.Success(events = listOf(scrapedEvent(title = "Show A", sourceId = "cassiopeia:show-a")), etag = null, lastModified = null)

                service.importFromSource(src)

                outcomeCount("test-source", "success") shouldBe 1.0
                registry
                    .find("importer.run.duration")
                    .tag("source", "test-source")
                    .timer()!!
                    .count() shouldBe 1L
            }

        @Test
        fun `a 304 is not_modified rather than success — it imported nothing and that is fine`() =
            runTest {
                coEvery { cassiopeiaImporter.importEvents(any(), any(), any()) } returns ImportResult.NotModified

                service.importFromSource(source(etag = "\"old-etag\""))

                outcomeCount("test-source", "not_modified") shouldBe 1.0
                outcomeCount("test-source", "success") shouldBe 0.0
            }

        /**
         * The column and the in-memory gauge have to agree: [MetricsRefreshService] republishes from
         * the column every minute, and a disagreement would read as clock skew.
         */
        @Test
        fun `a successful run stamps last_success_at, and the gauge agrees with it`() =
            runTest {
                coEvery { cassiopeiaImporter.importEvents(any(), any(), any()) } returns
                    ImportResult.Success(events = listOf(scrapedEvent()), etag = null, lastModified = null)

                service.importFromSource(source())

                coVerify { eventSourceRepository.save(match { it.lastSuccessAt != null && it.lastSuccessAt == it.lastImportAt }) }
                registry.find("importer.source.last_success").tag("source", "test-source").gauge() shouldNotBe null
            }

        @Test
        fun `a 304 stamps last_success_at too — the venue answered, which is the scraper working`() =
            runTest {
                coEvery { cassiopeiaImporter.importEvents(any(), any(), any()) } returns ImportResult.NotModified

                service.importFromSource(source(etag = "\"old-etag\""))

                coVerify { eventSourceRepository.save(match { it.lastSuccessAt != null }) }
                registry.find("importer.source.last_success").tag("source", "test-source").gauge() shouldNotBe null
            }

        /**
         * The other half of #659: a 304 must not write the number an emptied source would. `loge`
         * reported `lastEventCount = 0` on a run that succeeded with six events on the listing.
         */
        @Test
        fun `a 304 carries the previous event count forward instead of zeroing it`() =
            runTest {
                coEvery { cassiopeiaImporter.importEvents(any(), any(), any()) } returns ImportResult.NotModified

                service.importFromSource(source(etag = "\"old-etag\"", lastEventCount = 6))

                coVerify { eventSourceRepository.save(match { it.lastEventCount == 6 }) }
            }

        /**
         * `last_import_at` moves on a failure and `last_success_at` must not, or the staleness alert
         * can never fire.
         */
        @Test
        fun `a failed run moves last_import_at and leaves last_success_at where it was`() =
            runTest {
                val previousSuccess = Instant.parse("2026-06-13T04:00:00Z")
                coEvery { cassiopeiaImporter.importEvents(any(), any(), any()) } throws IllegalStateException("selector no longer matches")

                service.importFromSource(source().copy(lastSuccessAt = previousSuccess))

                coVerify {
                    eventSourceRepository.save(
                        match {
                            it.status == ImportStatus.FAILED.name &&
                                it.lastSuccessAt == previousSuccess &&
                                it.lastImportAt != previousSuccess
                        }
                    )
                }
            }

        @Test
        fun `an unknown source type is misconfigured rather than failed, because retrying cannot help`() =
            runTest {
                service.importFromSource(source(sourceType = "NONEXISTENT"))

                outcomeCount("test-source", "misconfigured") shouldBe 1.0
                outcomeCount("test-source", "failed") shouldBe 0.0
            }

        @Test
        fun `losing the claim is skipped, not failed — the other run is doing the work`() =
            runTest {
                coEvery { eventSourceRepository.claimForImport(any(), any(), any()) } returns 0

                service.importFromSource(source())

                outcomeCount("test-source", "skipped") shouldBe 1.0
                outcomeCount("test-source", "failed") shouldBe 0.0
            }

        @Test
        fun `a thrown import is failed, and records a scrape failure with its reason`() =
            runTest {
                coEvery { cassiopeiaImporter.importEvents(any(), any(), any()) } throws
                    HttpFetchException(403, "https://cassiopeia.example/events")

                service.importFromSource(source())

                outcomeCount("test-source", "failed") shouldBe 1.0
                registry
                    .find("importer.scrape.failures")
                    .tags("source", "test-source", "reason", "http_forbidden")
                    .counter()!!
                    .count() shouldBe 1.0
            }

        /**
         * The distinction the `operation` tag exists for: `skipped` is change detection reporting that
         * it worked.
         */
        @Test
        fun `writes are split into inserted, updated and skipped`() =
            runTest {
                // One row byte-identical to what the scraper returns, and one whose title has moved, built by
                // hand because deriving the "unchanged" row from the scraped event would compare it with itself.
                // The three titles differ deliberately: deduplication keys on date + title + start time, which
                // is how the first attempt at this test silently measured a single insert.
                val unchangedRow =
                    EventEntity(
                        id = 42L,
                        venueId = 10L,
                        title = "Same Show",
                        slug = "2026-06-15-test-venue-same-show",
                        eventDate = LocalDate.of(2026, 6, 15),
                        sourceId = "cassiopeia:same",
                        sourceUrl = "https://example.com/event/test",
                        eventSourceId = 1L,
                        eventType = "CONCERT",
                        status = "SCHEDULED"
                    )
                val staleRow =
                    unchangedRow.copy(
                        id = 43L,
                        sourceId = "cassiopeia:changed",
                        title = "Old Title",
                        slug = "2026-06-15-test-venue-old-title"
                    )

                coEvery { eventRepository.findBySourceIdIn(any()) } returns listOf(unchangedRow, staleRow).asFlow()

                val scraped =
                    listOf(
                        scrapedEvent(title = "Same Show", sourceId = "cassiopeia:same", eventDate = LocalDate.of(2026, 6, 15)),
                        scrapedEvent(title = "Changed Show", sourceId = "cassiopeia:changed", eventDate = LocalDate.of(2026, 6, 15)),
                        scrapedEvent(title = "New Show", sourceId = "cassiopeia:new", eventDate = LocalDate.of(2026, 6, 15))
                    )
                coEvery { cassiopeiaImporter.importEvents(any(), any(), any()) } returns
                    ImportResult.Success(events = scraped, etag = null, lastModified = null)

                service.importFromSource(source())

                fun written(operation: String) =
                    registry
                        .find("importer.events.written")
                        .tags("source", "test-source", "operation", operation)
                        .counter()
                        ?.count() ?: 0.0

                written("inserted") shouldBe 1.0
                written("updated") shouldBe 1.0
                written("skipped") shouldBe 1.0
            }
    }

    @Nested
    inner class UpsertAndArtistCreation {
        @Test
        fun `auto-creates unknown artists during import`() =
            runTest {
                val src = source()
                val events =
                    listOf(
                        scrapedEvent(
                            title = "Concert Night",
                            sourceId = "cassiopeia:concert-night",
                            artists = listOf(ScrapedArtist(name = "New Band", role = ArtistRole.HEADLINER))
                        )
                    )

                coEvery { cassiopeiaImporter.importEvents(any(), any(), any()) } returns
                    ImportResult.Success(events = events, etag = null, lastModified = null)

                service.importFromSource(src)

                coVerify {
                    artistRepository.insertIfAbsent("New Band", "new-band")
                }
            }

        @Test
        fun `reuses existing artist by slug instead of creating duplicate`() =
            runTest {
                val src = source()
                val existingArtist = ArtistEntity(id = 50L, name = "Existing Band", slug = "existing-band")

                coEvery { artistRepository.findBySlugIn(any()) } returns listOf(existingArtist).asFlow()

                val events =
                    listOf(
                        scrapedEvent(
                            title = "Show",
                            sourceId = "cassiopeia:show",
                            artists = listOf(ScrapedArtist(name = "Existing Band", role = ArtistRole.HEADLINER))
                        )
                    )

                coEvery { cassiopeiaImporter.importEvents(any(), any(), any()) } returns
                    ImportResult.Success(events = events, etag = null, lastModified = null)

                service.importFromSource(src)

                coVerify(exactly = 0) {
                    artistRepository.insertIfAbsent(any(), any())
                }

                coVerify {
                    eventArtistRepository.saveAll(
                        match<Iterable<EventArtistEntity>> { entities ->
                            entities.any { it.artistId == 50L }
                        }
                    )
                }
            }

        @Test
        fun `updates existing event instead of creating duplicate`() =
            runTest {
                val src = source()
                val existingEvent =
                    EventEntity(
                        id = 42L,
                        venueId = 10L,
                        title = "Old Title",
                        slug = "old-slug",
                        eventDate = LocalDate.of(2026, 6, 15),
                        sourceId = "cassiopeia:show",
                        eventSourceId = 1L
                    )

                coEvery { eventRepository.findBySourceIdIn(any()) } returns listOf(existingEvent).asFlow()

                val events =
                    listOf(
                        scrapedEvent(
                            title = "Updated Title",
                            sourceId = "cassiopeia:show",
                            eventDate = LocalDate.of(2026, 6, 15)
                        )
                    )

                coEvery { cassiopeiaImporter.importEvents(any(), any(), any()) } returns
                    ImportResult.Success(events = events, etag = null, lastModified = null)

                service.importFromSource(src)

                coVerify {
                    eventRepository.saveAll(
                        match<Iterable<EventEntity>> { entities ->
                            entities.any { it.id == 42L && it.title == "Updated Title" }
                        }
                    )
                }
            }

        @Test
        fun `skips saving unchanged events to avoid unnecessary database writes`() =
            runTest {
                val src = source()
                // Existing event in DB matches exactly what the scraper returns — no changes
                val existingEvent =
                    EventEntity(
                        id = 42L,
                        venueId = 10L,
                        title = "Concert Night",
                        slug = "2026-06-15-test-venue-concert-night",
                        eventDate = LocalDate.of(2026, 6, 15),
                        sourceId = "cassiopeia:show",
                        sourceUrl = "https://example.com/event/test",
                        eventSourceId = 1L,
                        eventType = "CONCERT",
                        status = "SCHEDULED"
                    )

                coEvery { eventRepository.findBySourceIdIn(any()) } returns listOf(existingEvent).asFlow()

                val events =
                    listOf(
                        scrapedEvent(
                            title = "Concert Night",
                            sourceId = "cassiopeia:show",
                            eventDate = LocalDate.of(2026, 6, 15)
                        )
                    )

                coEvery { cassiopeiaImporter.importEvents(any(), any(), any()) } returns
                    ImportResult.Success(events = events, etag = null, lastModified = null)

                val result = service.importFromSource(src)

                result.imported shouldBe true
                result.eventCount shouldBe 1

                coVerify(exactly = 0) {
                    eventRepository.saveAll(any<Iterable<EventEntity>>())
                }
            }

        @Test
        fun `creates event-artist associations with correct billing order`() =
            runTest {
                val src = source()
                val events =
                    listOf(
                        scrapedEvent(
                            title = "Multi-Artist Show",
                            sourceId = "cassiopeia:multi",
                            artists =
                                listOf(
                                    ScrapedArtist(name = "Headliner", role = ArtistRole.HEADLINER),
                                    ScrapedArtist(name = "Maid of Ace", role = ArtistRole.SUPPORT)
                                )
                        )
                    )

                coEvery { cassiopeiaImporter.importEvents(any(), any(), any()) } returns
                    ImportResult.Success(events = events, etag = null, lastModified = null)

                val savedAssociations = mutableListOf<EventArtistEntity>()
                coEvery { eventArtistRepository.saveAll(any<Iterable<EventArtistEntity>>()) } answers {
                    firstArg<Iterable<EventArtistEntity>>()
                        .mapIndexed { index, entity ->
                            entity.also { savedAssociations.add(it) }.copy(id = (300L + index))
                        }.asFlow()
                }

                service.importFromSource(src)

                savedAssociations.size shouldBe 2
                savedAssociations[0].billingOrder shouldBe 0
                savedAssociations[0].role shouldBe "HEADLINER"
                savedAssociations[1].billingOrder shouldBe 1
                savedAssociations[1].role shouldBe "SUPPORT"
            }
    }

    @Nested
    inner class Deduplication {
        @Test
        fun `deduplicates scraped events with same date and title`() =
            runTest {
                val src = source()
                val events =
                    listOf(
                        scrapedEvent(title = "Dup Event", eventDate = LocalDate.of(2026, 6, 15), sourceId = "cassiopeia:dup-1"),
                        scrapedEvent(title = "Dup Event", eventDate = LocalDate.of(2026, 6, 15), sourceId = "cassiopeia:dup-2")
                    )

                coEvery { cassiopeiaImporter.importEvents(any(), any(), any()) } returns
                    ImportResult.Success(events = events, etag = null, lastModified = null)

                val result = service.importFromSource(src)

                result.eventCount shouldBe 1
            }
    }

    @Nested
    inner class StaleEventCleanup {
        @Test
        fun `removes stale events no longer listed by source`() =
            runTest {
                val src = source()
                val eventDate = LocalDate.of(2026, 6, 15)

                // Currently scraped events
                val scrapedEvents =
                    listOf(
                        scrapedEvent(title = "Active Event", sourceId = "cassiopeia:active", eventDate = eventDate)
                    )

                // Existing events in DB — one is stale (not in scraped list)
                val activeEvent =
                    EventEntity(
                        id = 1L,
                        venueId = 10L,
                        title = "Active Event",
                        slug = "active",
                        eventDate = eventDate,
                        sourceId = "cassiopeia:active",
                        eventSourceId = 1L
                    )
                val staleEvent =
                    EventEntity(
                        id = 2L,
                        venueId = 10L,
                        title = "Removed Event",
                        slug = "removed",
                        eventDate = eventDate,
                        sourceId = "cassiopeia:removed",
                        eventSourceId = 1L
                    )

                coEvery { cassiopeiaImporter.importEvents(any(), any(), any()) } returns
                    ImportResult.Success(events = scrapedEvents, etag = null, lastModified = null)
                coEvery {
                    eventRepository.findByEventSourceIdAndEventDateBetween(any(), any(), any())
                } returns listOf(activeEvent, staleEvent).asFlow()

                service.importFromSource(src)

                coVerify {
                    eventRepository.deleteByIdIn(match { 2L in it })
                }
            }

        @Test
        fun `opens the cleanup window when the importer lists its whole programme`() =
            runTest {
                val src = source()
                val scrapedEvents = listOf(scrapedEvent(title = "Active Event", sourceId = "cassiopeia:active", eventDate = LocalDate.of(2026, 6, 15)))
                coEvery { cassiopeiaImporter.listsWholeProgramme } returns true
                coEvery { cassiopeiaImporter.importEvents(any(), any(), any()) } returns
                    ImportResult.Success(events = scrapedEvents, etag = null, lastModified = null)
                coEvery { eventRepository.findByEventSourceIdAndEventDateGreaterThanEqual(any(), any()) } returns emptyFlow()

                service.importFromSource(src)

                coVerify { eventRepository.findByEventSourceIdAndEventDateGreaterThanEqual(any(), any()) }
                coVerify(exactly = 0) { eventRepository.findByEventSourceIdAndEventDateBetween(any(), any(), any()) }
            }

        @Test
        fun `skips the cleanup when the scrape is incomplete, even for a whole programme`() =
            runTest {
                val src = source()
                val scrapedEvents = listOf(scrapedEvent(title = "Active Event", sourceId = "cassiopeia:active", eventDate = LocalDate.of(2026, 6, 15)))
                coEvery { cassiopeiaImporter.listsWholeProgramme } returns true
                coEvery { cassiopeiaImporter.importEvents(any(), any(), any()) } returns
                    ImportResult.Success(events = scrapedEvents, etag = null, lastModified = null, complete = false)

                service.importFromSource(src)

                coVerify(exactly = 0) { eventRepository.findByEventSourceIdAndEventDateGreaterThanEqual(any(), any()) }
                coVerify(exactly = 0) { eventRepository.findByEventSourceIdAndEventDateBetween(any(), any(), any()) }
                coVerify(exactly = 0) { eventRepository.deleteByIdIn(any()) }
            }

        @Test
        fun `keeps a stored event whose dateless row was dropped for a failed page, and still removes one the venue took down`() =
            runTest {
                val src = source()
                val eventDate = LocalDate.of(2026, 6, 15)
                val scrapedEvents = listOf(scrapedEvent(title = "Active Event", sourceId = "cassiopeia:active", eventDate = eventDate))

                fun stored(
                    id: Long,
                    sourceId: String
                ) = EventEntity(id = id, venueId = 10L, title = sourceId, slug = sourceId, eventDate = eventDate, sourceId = sourceId, eventSourceId = 1L)

                coEvery { cassiopeiaImporter.listsWholeProgramme } returns true
                coEvery { cassiopeiaImporter.importEvents(any(), any(), any()) } returns
                    ImportResult.Success(events = scrapedEvents, etag = null, lastModified = null, spared = setOf("cassiopeia:dateless"))
                coEvery { eventRepository.findByEventSourceIdAndEventDateGreaterThanEqual(any(), any()) } returns
                    listOf(stored(1L, "cassiopeia:active"), stored(2L, "cassiopeia:dateless"), stored(3L, "cassiopeia:removed")).asFlow()

                service.importFromSource(src)

                coVerify(exactly = 1) { eventRepository.deleteByIdIn(listOf(3L)) }
                coVerify(exactly = 0) { eventRepository.deleteByIdIn(match { 2L in it }) }
            }

        @Test
        fun `does not delete events when scraped list is empty`() =
            runTest {
                val src = source()

                coEvery { cassiopeiaImporter.importEvents(any(), any(), any()) } returns
                    ImportResult.Success(events = emptyList(), etag = null, lastModified = null)

                service.importFromSource(src)

                coVerify(exactly = 0) {
                    eventRepository.deleteByIdIn(any())
                }
            }
    }

    @Nested
    inner class ImportConcurrently {
        @Test
        fun `empty source list returns empty result list`() =
            runTest {
                val results = service.importConcurrently(emptyList())

                results shouldBe emptyList()
            }

        @Test
        fun `invokes importFromSource for each source and preserves result ordering`() =
            runTest {
                val src1 = source(id = 1L, slug = "source-1")
                val src2 = source(id = 2L, slug = "source-2")
                val src3 = source(id = 3L, slug = "source-3")

                coEvery { cassiopeiaImporter.importEvents(any(), any(), any()) } returns
                    ImportResult.Success(events = emptyList(), etag = null, lastModified = null)

                val results = service.importConcurrently(listOf(src1, src2, src3))

                results.size shouldBe 3
                results[0].sourceSlug shouldBe "source-1"
                results[1].sourceSlug shouldBe "source-2"
                results[2].sourceSlug shouldBe "source-3"
            }

        @Test
        fun `one source failure does not prevent other sources from completing`() =
            runTest {
                val src1 = source(id = 1L, slug = "success-source", url = "https://example.com/source-1")
                val src2 = source(id = 2L, slug = "failing-source", url = "https://example.com/source-2")
                val src3 = source(id = 3L, slug = "another-success", url = "https://example.com/source-3")

                // src1 and src3 succeed; src2 throws
                coEvery { cassiopeiaImporter.importEvents(src1.url, any(), any()) } returns
                    ImportResult.Success(events = listOf(scrapedEvent(sourceId = "cassiopeia:s1")), etag = null, lastModified = null)
                coEvery { cassiopeiaImporter.importEvents(src2.url, any(), any()) } throws
                    RuntimeException("Connection refused")
                coEvery { cassiopeiaImporter.importEvents(src3.url, any(), any()) } returns
                    ImportResult.Success(events = listOf(scrapedEvent(sourceId = "cassiopeia:s3")), etag = null, lastModified = null)

                val results = service.importConcurrently(listOf(src1, src2, src3))

                // All three results returned — failure is isolated to the individual source
                results.size shouldBe 3
                results[0].imported shouldBe true
                results[1].imported shouldBe false
                results[1].error shouldBe "Connection refused"
                results[2].imported shouldBe true
            }
    }

    @Nested
    inner class ImportAll {
        @Test
        fun `importAll processes all enabled sources`() =
            runTest {
                val src1 = source(id = 1L, slug = "source-1")
                val src2 = source(id = 2L, slug = "source-2")

                coEvery { eventSourceRepository.findByEnabledTrue() } returns listOf(src1, src2).asFlow()
                coEvery { cassiopeiaImporter.importEvents(any(), any(), any()) } returns
                    ImportResult.Success(events = emptyList(), etag = null, lastModified = null)

                val results = service.importAll()

                results.size shouldBe 2
            }

        @Test
        fun `importAll returns empty list when no sources enabled`() =
            runTest {
                coEvery { eventSourceRepository.findByEnabledTrue() } returns emptyFlow()

                val results = service.importAll()

                results.size shouldBe 0
            }
    }

    @Nested
    inner class ImportBySlug {
        @Test
        fun `importBySlug delegates to importFromSource`() =
            runTest {
                val src = source(slug = "my-source")
                coEvery { eventSourceRepository.findBySlug("my-source") } returns src
                coEvery { cassiopeiaImporter.importEvents(any(), any(), any()) } returns
                    ImportResult.NotModified

                val result = service.importBySlug("my-source")

                result.sourceSlug shouldBe "my-source"
                result.imported shouldBe false
            }

        @Test
        fun `importBySlug throws EventSourceNotFoundException for unknown slug`() =
            runTest {
                coEvery { eventSourceRepository.findBySlug("unknown") } returns null

                shouldThrow<EventSourceNotFoundException> {
                    service.importBySlug("unknown")
                }
            }
    }

    @Nested
    inner class EnumParsing {
        @Test
        fun `unknown event type falls back to OTHER`() =
            runTest {
                val src = source()
                val events =
                    listOf(
                        scrapedEvent(title = "Weird Type", sourceId = "cassiopeia:weird", eventType = "UNKNOWN_TYPE")
                    )

                coEvery { cassiopeiaImporter.importEvents(any(), any(), any()) } returns
                    ImportResult.Success(events = events, etag = null, lastModified = null)

                val savedEvents = mutableListOf<EventEntity>()
                coEvery { eventRepository.saveAll(any<Iterable<EventEntity>>()) } answers {
                    firstArg<Iterable<EventEntity>>()
                        .map { entity ->
                            entity.copy(id = entity.id ?: 100L).also { savedEvents.add(it) }
                        }.asFlow()
                }

                service.importFromSource(src)

                savedEvents.first().eventType shouldBe "OTHER"
            }

        @Test
        fun `unknown event status falls back to SCHEDULED`() =
            runTest {
                val src = source()
                val events =
                    listOf(
                        scrapedEvent(title = "Bad Status", sourceId = "cassiopeia:bad", status = "INVALID_STATUS")
                    )

                coEvery { cassiopeiaImporter.importEvents(any(), any(), any()) } returns
                    ImportResult.Success(events = events, etag = null, lastModified = null)

                val savedEvents = mutableListOf<EventEntity>()
                coEvery { eventRepository.saveAll(any<Iterable<EventEntity>>()) } answers {
                    firstArg<Iterable<EventEntity>>()
                        .map { entity ->
                            entity.copy(id = entity.id ?: 100L).also { savedEvents.add(it) }
                        }.asFlow()
                }

                service.importFromSource(src)

                savedEvents.first().status shouldBe "SCHEDULED"
            }
    }

    @Nested
    inner class ETagAndLastModified {
        @Test
        fun `successful import updates etag and lastModified on source`() =
            runTest {
                val src = source(etag = "\"old\"", lastModified = "Mon, 01 Jan 2026 00:00:00 GMT")

                coEvery { cassiopeiaImporter.importEvents(any(), any(), any()) } returns
                    ImportResult.Success(
                        events = listOf(scrapedEvent()),
                        etag = "\"new-etag\"",
                        lastModified = "Wed, 15 Jun 2026 00:00:00 GMT"
                    )

                service.importFromSource(src)

                coVerify {
                    eventSourceRepository.save(
                        match {
                            it.status == ImportStatus.SUCCESS.name &&
                                it.etag == "\"new-etag\"" &&
                                it.lastModified == "Wed, 15 Jun 2026 00:00:00 GMT"
                        }
                    )
                }
            }
    }

    @Nested
    inner class OptimisticLockingRetry {
        @Test
        fun `retries markSuccess with fresh entity on OptimisticLockingFailureException`() =
            runTest {
                val src = source()
                val freshSource = source(id = 1L).copy(version = 5L)

                coEvery { cassiopeiaImporter.importEvents(any(), any(), any()) } returns
                    ImportResult.Success(events = listOf(scrapedEvent()), etag = null, lastModified = null)

                // The claim is an UPDATE, so markSuccess is the first save; it throws once and the retry succeeds.
                var saveCallCount = 0
                coEvery { eventSourceRepository.save(any()) } answers {
                    saveCallCount++
                    val entity = firstArg<EventSourceEntity>()
                    if (saveCallCount == 1 && entity.status == ImportStatus.SUCCESS.name) {
                        throw OptimisticLockingFailureException("Version conflict")
                    }
                    entity
                }
                coEvery { eventSourceRepository.findById(1L) } returns freshSource

                val result = service.importFromSource(src)

                result.imported shouldBe true
                coVerify { eventSourceRepository.findById(1L) }
                coVerify(atLeast = 2) { eventSourceRepository.save(any()) }
            }

        @Test
        fun `retries markFailed with fresh entity on OptimisticLockingFailureException`() =
            runTest {
                val src = source()
                val freshSource = source(id = 1L).copy(version = 5L)

                coEvery { cassiopeiaImporter.importEvents(any(), any(), any()) } throws
                    RuntimeException("Network timeout")

                // The claim is an UPDATE, so markFailed is the first save; it throws once and the retry succeeds.
                var saveCallCount = 0
                coEvery { eventSourceRepository.save(any()) } answers {
                    saveCallCount++
                    val entity = firstArg<EventSourceEntity>()
                    if (saveCallCount == 1 && entity.status == ImportStatus.FAILED.name) {
                        throw OptimisticLockingFailureException("Version conflict")
                    }
                    entity
                }
                coEvery { eventSourceRepository.findById(1L) } returns freshSource

                val result = service.importFromSource(src)

                result.imported shouldBe false
                result.error shouldBe "Network timeout"
                coVerify { eventSourceRepository.findById(1L) }
            }
    }

    @Nested
    inner class GlobalConcurrencyBound {
        /**
         * The concurrency limit must be global: a scheduled batch and a manual fire-and-forget trigger
         * together must never exceed `maxConcurrency`.
         */
        @Test
        fun `scheduled batch and manual trigger together never exceed maxConcurrency`() =
            runTest {
                val active = AtomicInteger(0)
                val maxObserved = AtomicInteger(0)
                val maxConcurrency = 2

                val boundedService =
                    EventImportService(
                        eventSourceRepository = eventSourceRepository,
                        eventUpsertService = eventUpsertService,
                        eventEnrichmentService = eventEnrichmentService,
                        eventImporters = listOf(ConcurrencyTrackingImporter(active, maxObserved)),
                        venueRepository = venueRepository,
                        transactionalOperator = transactionalOperator,
                        metrics = metrics,
                        fieldCoverageService = fieldCoverageService,
                        descriptionTranslationService = descriptionTranslationService,
                        artistLookupSweep = artistLookupSweep,
                        robotsRulesCache = robotsRulesCache,
                        venueProgrammeStore = venueProgrammeStore,
                        festivalLinker = festivalLinker,
                        maxConcurrency = maxConcurrency
                    )

                val batchSources = (1..4).map { source(id = it.toLong(), slug = "batch-$it") }
                val manualSource = source(id = 99L, slug = "manual")

                // Run a scheduled batch of 4 concurrently with a manual single-source import.
                coroutineScope {
                    val batch = async { boundedService.importConcurrently(batchSources) }
                    val manual = async { boundedService.importFromSource(manualSource) }

                    batch.await().size shouldBe 4
                    manual.await().sourceSlug shouldBe "manual"
                }

                // Never exceeded the global bound — the manual path did not stack on top of the batch...
                maxObserved.get() shouldBeLessThanOrEqual maxConcurrency
                // ...and the bound was actually reached, proving the two paths shared one permit pool.
                maxObserved.get() shouldBe maxConcurrency
            }
    }

    /** The collapse guard's streak, counter and log line (#5934); the judgement itself is [EventUpsertServiceStaleCleanupTest]'s. */
    @Nested
    inner class CollapseStreak {
        private val today = LocalDate.of(2026, 6, 15)

        /** 30 rows held in the window, of which the scrape lists [listed]. */
        private fun scrapeListing(
            src: EventSourceEntity,
            listed: Int
        ) {
            val held =
                (1..30).map {
                    EventEntity(
                        id = it.toLong(),
                        venueId = 10L,
                        title = "Held $it",
                        slug = "held-$it",
                        eventDate = today,
                        sourceId = "cassiopeia:$it",
                        eventSourceId = 1L
                    )
                }
            coEvery { eventRepository.findByEventSourceIdAndEventDateBetween(any(), any(), any()) } returns held.asFlow()
            coEvery { cassiopeiaImporter.importEvents(src.url, any(), any()) } returns
                ImportResult.Success(
                    events = held.take(listed).map { scrapedEvent(title = it.title, sourceId = it.sourceId) },
                    etag = null,
                    lastModified = null
                )
        }

        private suspend fun captureLogs(block: suspend () -> Unit): List<ILoggingEvent> {
            val log = LoggerFactory.getLogger(EventImportService::class.java) as Logger
            val appender = ListAppender<ILoggingEvent>().apply { start() }
            log.addAppender(appender)
            try {
                block()
            } finally {
                log.detachAppender(appender)
                appender.stop()
            }
            return appender.list.toList()
        }

        private fun collapses(slug: String) =
            registry
                .find("importer.source.collapses")
                .tag("source", slug)
                .counter()
                ?.count()

        @Test
        fun `a collapsed run keeps the rows, counts the collapse, writes the streak and logs a WARN with the slug and both counts`() =
            runTest {
                val src = source(slug = "uber-arena")
                scrapeListing(src, listed = 9)

                val logs = captureLogs { service.importFromSource(src) }

                coVerify(exactly = 0) { eventRepository.deleteByIdIn(any()) }
                coVerify { eventSourceRepository.save(match { it.status == ImportStatus.SUCCESS.name && it.collapseStreak == 1 }) }
                collapses("uber-arena") shouldBe 1.0
                val warn = logs.single { it.level == Level.WARN }
                warn.formattedMessage shouldBe
                    "Skipped the stale cleanup for 'uber-arena', collapse 1 in a row: 21 of the 30 upcoming event(s) held are no longer listed"
            }

        @Test
        fun `the third collapse in a row runs the cleanup and logs the acceptance at INFO`() =
            runTest {
                val src = source(slug = "uber-arena", collapseStreak = 2)
                scrapeListing(src, listed = 9)

                val logs = captureLogs { service.importFromSource(src) }

                coVerify { eventRepository.deleteByIdIn(match { it.size == 21 }) }
                coVerify { eventSourceRepository.save(match { it.collapseStreak == 3 }) }
                logs.none { it.level == Level.WARN } shouldBe true
                logs.single { it.formattedMessage.startsWith("Accepted the collapse of 'uber-arena' after 3 runs in a row") }.level shouldBe Level.INFO
            }

        @Test
        fun `a normal run resets the streak to 0 and counts nothing`() =
            runTest {
                val src = source(slug = "uber-arena", collapseStreak = 2)
                scrapeListing(src, listed = 30)

                service.importFromSource(src)

                coVerify { eventSourceRepository.save(match { it.status == ImportStatus.SUCCESS.name && it.collapseStreak == 0 }) }
                collapses("uber-arena") shouldBe null
            }

        @Test
        fun `an incomplete scrape leaves the streak and deletes nothing`() =
            runTest {
                val src = source(slug = "uber-arena", collapseStreak = 2)
                scrapeListing(src, listed = 9)
                coEvery { cassiopeiaImporter.importEvents(src.url, any(), any()) } returns
                    ImportResult.Success(events = listOf(scrapedEvent()), etag = null, lastModified = null, complete = false)

                service.importFromSource(src)

                coVerify(exactly = 0) { eventRepository.deleteByIdIn(any()) }
                coVerify { eventSourceRepository.save(match { it.status == ImportStatus.SUCCESS.name && it.collapseStreak == 2 }) }
            }

        @Test
        fun `a 304 carries the streak forward`() =
            runTest {
                val src = source(slug = "uber-arena", etag = "\"e\"", collapseStreak = 2)
                coEvery { cassiopeiaImporter.importEvents(any(), any(), any()) } returns ImportResult.NotModified

                service.importFromSource(src)

                coVerify { eventSourceRepository.save(match { it.status == ImportStatus.SUCCESS.name && it.collapseStreak == 2 }) }
            }

        @Test
        fun `a failed run leaves the streak`() =
            runTest {
                val src = source(slug = "uber-arena", collapseStreak = 1)
                coEvery { cassiopeiaImporter.importEvents(any(), any(), any()) } throws HttpFetchException(503, src.url)

                service.importFromSource(src)

                coVerify { eventSourceRepository.save(match { it.status == ImportStatus.FAILED.name && it.collapseStreak == 1 }) }
            }
    }
}

/**
 * Test [EventImporter] recording the peak number of concurrent [importEvents] calls, suspending
 * via [delay] so overlaps are observable under `runTest`'s virtual time.
 */
private class ConcurrencyTrackingImporter(
    private val active: AtomicInteger,
    private val maxObserved: AtomicInteger
) : EventImporter {
    override val eventSource = EventSource.CASSIOPEIA

    override suspend fun importEvents(
        url: String,
        etag: String?,
        lastModified: String?
    ): ImportResult {
        val current = active.incrementAndGet()
        maxObserved.updateAndGet { maxOf(it, current) }
        try {
            delay(IN_FLIGHT_MILLIS)
        } finally {
            active.decrementAndGet()
        }
        return ImportResult.Success(events = emptyList(), etag = null, lastModified = null)
    }

    private companion object {
        const val IN_FLIGHT_MILLIS = 50L
    }
}
