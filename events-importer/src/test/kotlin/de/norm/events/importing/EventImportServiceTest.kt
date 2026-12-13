package de.norm.events.importing

import de.norm.events.event.EventEntity
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.ImportResult
import de.norm.events.scraper.ScrapedEvent
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.coVerifyOrder
import io.mockk.slot
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.springframework.dao.OptimisticLockingFailureException

/** Importing one source: the claim, the result, the closing save and the validators it keeps. */
class EventImportServiceTest : EventImportServiceTestBase() {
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
}
