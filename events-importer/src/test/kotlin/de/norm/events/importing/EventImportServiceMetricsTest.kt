package de.norm.events.importing

import de.norm.events.event.EventEntity
import de.norm.events.scraper.HttpFetchException
import de.norm.events.scraper.ImportResult
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.mockk.coEvery
import io.mockk.coVerify
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.LocalDate

/** What an import run records in the importer metrics. */
class EventImportServiceMetricsTest : EventImportServiceTestBase() {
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
}
