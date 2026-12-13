package de.norm.events.importing

import de.norm.events.scraper.EventImporter
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.ImportResult
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.ints.shouldBeLessThanOrEqual
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import java.util.concurrent.atomic.AtomicInteger

/** Importing several sources at once, by slug, and under the global concurrency bound. */
class EventImportServiceBatchTest : EventImportServiceTestBase() {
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
