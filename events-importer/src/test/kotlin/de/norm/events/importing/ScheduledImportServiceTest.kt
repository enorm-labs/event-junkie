package de.norm.events.importing

import de.norm.events.scraper.EventImporter
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.ImportResult
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.springframework.boot.convert.ApplicationConversionService
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset

class ScheduledImportServiceTest {
    private val eventSourceRepository: EventSourceRepository = mockk(relaxed = true)
    private val importJobLauncher: ImportJobLauncher = mockk(relaxed = true)

    private val now: Instant = Instant.parse("2026-05-14T12:00:00Z")

    /** Fixed clock pinned to [now] so tick() uses the same reference time as the test fixtures. */
    private val fixedClock: Clock = Clock.fixed(now, ZoneOffset.UTC)
    private val service = ScheduledImportService(eventSourceRepository, importJobLauncher, fixedClock)

    private fun source(
        id: Long = 1L,
        slug: String = "test-source",
        status: String = ImportStatus.SUCCESS.name,
        importIntervalMinutes: Int = 60,
        retryCount: Int = 0,
        maxRetries: Int = 3,
        lastImportAt: Instant? = null,
        sourceType: String = "CASSIOPEIA"
    ) = EventSourceEntity(
        id = id,
        venueId = 1L,
        name = "Test Source",
        slug = slug,
        url = "https://example.com",
        sourceType = sourceType,
        enabled = true,
        importIntervalMinutes = importIntervalMinutes,
        retryCount = retryCount,
        maxRetries = maxRetries,
        lastImportAt = lastImportAt,
        status = status
    )

    @Nested
    inner class IsDue {
        @Test
        fun `source with no last import is always due`() {
            val result = service.isDue(source(lastImportAt = null), now)
            result shouldBe true
        }

        @Test
        fun `IDLE source with existing lastImportAt is always due`() {
            // After retry(), lastImportAt is preserved but status is IDLE — should still be due
            val thirtyMinAgo = now.minus(Duration.ofMinutes(30))
            val result =
                service.isDue(
                    source(
                        importIntervalMinutes = 1440,
                        lastImportAt = thirtyMinAgo,
                        status = ImportStatus.IDLE.name
                    ),
                    now
                )
            result shouldBe true
        }

        @Test
        fun `source imported longer ago than interval is due`() {
            val twoHoursAgo = now.minus(Duration.ofHours(2))
            val result = service.isDue(source(importIntervalMinutes = 60, lastImportAt = twoHoursAgo), now)
            result shouldBe true
        }

        @Test
        fun `source imported less than interval ago is not due`() {
            val thirtyMinAgo = now.minus(Duration.ofMinutes(30))
            val result = service.isDue(source(importIntervalMinutes = 60, lastImportAt = thirtyMinAgo), now)
            result shouldBe false
        }

        @Test
        fun `source imported exactly at interval boundary is not due`() {
            val exactlyOneHourAgo = now.minus(Duration.ofHours(1))
            val result = service.isDue(source(importIntervalMinutes = 60, lastImportAt = exactlyOneHourAgo), now)
            result shouldBe false
        }

        @Test
        fun `failed source with retryCount 1 uses 2x backoff`() {
            // Base interval = 60min, backoff = 2^1 = 2x → effective = 120min
            val ninetyMinAgo = now.minus(Duration.ofMinutes(90))
            val result =
                service.isDue(
                    source(
                        importIntervalMinutes = 60,
                        lastImportAt = ninetyMinAgo,
                        status = ImportStatus.FAILED.name,
                        retryCount = 1
                    ),
                    now
                )
            // 90min < 120min effective interval → not due yet
            result shouldBe false
        }

        @Test
        fun `failed source with retryCount 1 becomes due after 2x interval`() {
            // Base interval = 60min, backoff = 2^1 = 2x → effective = 120min
            val threeHoursAgo = now.minus(Duration.ofHours(3))
            val result =
                service.isDue(
                    source(
                        importIntervalMinutes = 60,
                        lastImportAt = threeHoursAgo,
                        status = ImportStatus.FAILED.name,
                        retryCount = 1
                    ),
                    now
                )
            // 180min > 120min effective interval → due
            result shouldBe true
        }

        @Test
        fun `failed source with retryCount 3 uses 8x backoff while it stays under the cap`() {
            // Base interval = 30min, backoff = 2^3 = 8x → effective = 240min, still under 6h,
            // so a short-interval source keeps the doubling schedule it always had.
            // maxRetries = 5 so retryCount = 3 is still retrying rather than spent.
            val threeHoursAgo = now.minus(Duration.ofHours(3))
            val result =
                service.isDue(
                    source(
                        importIntervalMinutes = 30,
                        lastImportAt = threeHoursAgo,
                        status = ImportStatus.FAILED.name,
                        retryCount = 3,
                        maxRetries = 5
                    ),
                    now
                )
            // 180min < 240min effective interval → not due yet
            result shouldBe false
        }

        @Test
        fun `retry interval never exceeds six hours, whatever the source interval`() {
            // The #659 regression. Base interval = 1440min (the default), backoff = 2^1 = 2x.
            // Uncapped that is 48h — which is exactly the gap loge sat in between its failure
            // on 2026-08-21 11:54 and its next attempt on 2026-08-23 11:55.
            val sevenHoursAgo = now.minus(Duration.ofHours(7))
            val result =
                service.isDue(
                    source(
                        importIntervalMinutes = EventSourceEntity.DEFAULT_IMPORT_INTERVAL_MINUTES,
                        lastImportAt = sevenHoursAgo,
                        status = ImportStatus.FAILED.name,
                        retryCount = 1
                    ),
                    now
                )
            // 7h > the 6h cap → due, rather than waiting another 41h
            result shouldBe true
        }

        @Test
        fun `a daily source is not retried before the six-hour cap elapses`() {
            val fiveHoursAgo = now.minus(Duration.ofHours(5))
            val result =
                service.isDue(
                    source(
                        importIntervalMinutes = EventSourceEntity.DEFAULT_IMPORT_INTERVAL_MINUTES,
                        lastImportAt = fiveHoursAgo,
                        status = ImportStatus.FAILED.name,
                        retryCount = 1
                    ),
                    now
                )
            result shouldBe false
        }

        @Test
        fun `a spent retry budget returns the source to its own interval rather than off the schedule`() {
            // retryCount past maxRetries: the shortened retry cadence ends, the normal one resumes.
            // Base interval = 60min and the last attempt was 2h ago → due.
            val twoHoursAgo = now.minus(Duration.ofHours(2))
            val result =
                service.isDue(
                    source(
                        importIntervalMinutes = 60,
                        lastImportAt = twoHoursAgo,
                        status = ImportStatus.FAILED.name,
                        retryCount = 4,
                        maxRetries = 3
                    ),
                    now
                )
            result shouldBe true
        }

        @Test
        fun `a daily source gets a third retry six hours after its third failure`() {
            // #6952: maxRetries counts retries, so the default 3 retries at +6 h, +12 h and +18 h.
            fun dueAfter(hours: Long) =
                service.isDue(
                    source(
                        importIntervalMinutes = EventSourceEntity.DEFAULT_IMPORT_INTERVAL_MINUTES,
                        lastImportAt = now.minus(Duration.ofHours(hours)),
                        status = ImportStatus.FAILED.name,
                        retryCount = 3,
                        maxRetries = EventSourceEntity.DEFAULT_MAX_RETRIES
                    ),
                    now
                )
            dueAfter(5) shouldBe false
            dueAfter(7) shouldBe true
        }

        @Test
        fun `a daily source waits out its own interval after the fourth failure`() {
            val result =
                service.isDue(
                    source(
                        importIntervalMinutes = EventSourceEntity.DEFAULT_IMPORT_INTERVAL_MINUTES,
                        lastImportAt = now.minus(Duration.ofHours(7)),
                        status = ImportStatus.FAILED.name,
                        retryCount = 4,
                        maxRetries = EventSourceEntity.DEFAULT_MAX_RETRIES
                    ),
                    now
                )
            result shouldBe false
        }

        @Test
        fun `maxRetries 0 gives no retry, so a failed source keeps its plain interval`() {
            // Base interval = 60min; a retry would double it to 120min. 90min ago → due only without one.
            val result =
                service.isDue(
                    source(
                        importIntervalMinutes = 60,
                        lastImportAt = now.minus(Duration.ofMinutes(90)),
                        status = ImportStatus.FAILED.name,
                        retryCount = 1,
                        maxRetries = 0
                    ),
                    now
                )
            result shouldBe true
        }

        @Test
        fun `a source past its retry budget still waits out its own interval`() {
            // The fallback is the base interval, not "always due" — a permanently broken daily
            // source is attempted once a day, not once a tick.
            val twoHoursAgo = now.minus(Duration.ofHours(2))
            val result =
                service.isDue(
                    source(
                        importIntervalMinutes = EventSourceEntity.DEFAULT_IMPORT_INTERVAL_MINUTES,
                        lastImportAt = twoHoursAgo,
                        status = ImportStatus.FAILED.name,
                        retryCount = 10,
                        maxRetries = 3
                    ),
                    now
                )
            result shouldBe false
        }

        @Test
        fun `successful source with retryCount 0 uses base interval without backoff`() {
            val twoHoursAgo = now.minus(Duration.ofHours(2))
            val result =
                service.isDue(
                    source(
                        importIntervalMinutes = 60,
                        lastImportAt = twoHoursAgo,
                        status = ImportStatus.SUCCESS.name,
                        retryCount = 0
                    ),
                    now
                )
            result shouldBe true
        }
    }

    @Nested
    inner class ResetStuckSources {
        @BeforeEach
        fun setUp() {
            // Default: no due sources
            coEvery { eventSourceRepository.findDueForImport(any()) } returns emptyFlow()
        }

        @Test
        fun `tick resets sources stuck in RUNNING beyond staleness timeout`() =
            runTest {
                val stuckSource =
                    source(
                        status = ImportStatus.RUNNING.name,
                        lastImportAt = now.minus(Duration.ofMinutes(45))
                    )
                coEvery { eventSourceRepository.findStuckSources(any()) } returns listOf(stuckSource).asFlow()

                service.tick()

                coVerify {
                    eventSourceRepository.save(
                        match {
                            it.status == ImportStatus.FAILED.name &&
                                it.retryCount == stuckSource.retryCount + 1 &&
                                it.lastError?.contains("timed out") == true
                        }
                    )
                }
            }

        @Nested
        inner class WithALongerImporterLimit {
            private val slowImporter =
                object : EventImporter {
                    override val eventSource = EventSource.BKA_THEATER
                    override val maxRunDuration: Duration = Duration.ofMinutes(90)

                    override suspend fun importEvents(
                        url: String,
                        etag: String?,
                        lastModified: String?
                    ): ImportResult = ImportResult.NotModified
                }

            private val limitAwareService =
                ScheduledImportService(
                    eventSourceRepository,
                    importJobLauncher,
                    fixedClock,
                    Duration.ofMinutes(30),
                    listOf(slowImporter)
                )

            private fun running(
                sourceType: String,
                minutes: Long
            ) = source(
                slug = sourceType.lowercase(),
                status = ImportStatus.RUNNING.name,
                lastImportAt = now.minus(Duration.ofMinutes(minutes)),
                sourceType = sourceType
            )

            @Test
            fun `a run inside the importer's limit stays RUNNING past the global timeout`() =
                runTest {
                    coEvery { eventSourceRepository.findStuckSources(any()) } returns listOf(running("BKA_THEATER", 45)).asFlow()

                    limitAwareService.tick()

                    coVerify(exactly = 0) { eventSourceRepository.save(any()) }
                }

            @Test
            fun `a run past the importer's limit is reset, naming that limit`() =
                runTest {
                    coEvery { eventSourceRepository.findStuckSources(any()) } returns listOf(running("BKA_THEATER", 95)).asFlow()

                    limitAwareService.tick()

                    coVerify {
                        eventSourceRepository.save(
                            match {
                                it.status == ImportStatus.FAILED.name &&
                                    it.lastError == "Import timed out (stuck in RUNNING for >90 minutes)"
                            }
                        )
                    }
                }

            @Test
            fun `another source is still reset at the global timeout`() =
                runTest {
                    coEvery { eventSourceRepository.findStuckSources(any()) } returns listOf(running("CASSIOPEIA", 31)).asFlow()

                    limitAwareService.tick()

                    coVerify {
                        eventSourceRepository.save(
                            match {
                                it.status == ImportStatus.FAILED.name &&
                                    it.lastError == "Import timed out (stuck in RUNNING for >30 minutes)"
                            }
                        )
                    }
                }

            @Test
            fun `Spring hands the scheduler every importer`() {
                // A bare context lacks Boot's converters, which the `@Value` default `30m` needs.
                ApplicationContextRunner()
                    .withInitializer { it.beanFactory.conversionService = ApplicationConversionService.getSharedInstance() }
                    .withBean(EventSourceRepository::class.java, { eventSourceRepository })
                    .withBean(ImportJobLauncher::class.java, { importJobLauncher })
                    .withBean(EventImporter::class.java, { slowImporter })
                    .withBean(ScheduledImportService::class.java)
                    .run { context ->
                        context.startupFailure?.let { throw AssertionError("the application context failed to start", it) }
                        coEvery { eventSourceRepository.findStuckSources(any()) } returns
                            listOf(running("BKA_THEATER", 45).copy(lastImportAt = Instant.now().minus(Duration.ofMinutes(45)))).asFlow()

                        runTest { context.getBean(ScheduledImportService::class.java).tick() }

                        coVerify(exactly = 0) { eventSourceRepository.save(any()) }
                    }
            }
        }

        @Test
        fun `tick does not reset sources when none are stuck`() =
            runTest {
                coEvery { eventSourceRepository.findStuckSources(any()) } returns emptyFlow()

                service.tick()

                coVerify(exactly = 0) {
                    eventSourceRepository.save(any())
                }
            }
    }

    @Nested
    inner class ImportDueSources {
        @BeforeEach
        fun setUp() {
            // Default: no stuck sources
            coEvery { eventSourceRepository.findStuckSources(any()) } returns emptyFlow()
        }

        @Test
        fun `tick hands the due sources to the launcher`() =
            runTest {
                val dueSource = source(lastImportAt = null)
                coEvery { eventSourceRepository.findDueForImport(any()) } returns listOf(dueSource).asFlow()
                every { importJobLauncher.launchScheduled(any()) } returns listOf(dueSource)

                service.tick()

                verify(exactly = 1) { importJobLauncher.launchScheduled(listOf(dueSource)) }
            }

        @Test
        fun `tick skips sources that are not yet due after per-source filtering`() =
            runTest {
                // Source returned by the broad query but not yet due based on its individual interval
                val notYetDue =
                    source(
                        importIntervalMinutes = 1440,
                        lastImportAt = now.minus(Duration.ofHours(1))
                    )
                coEvery { eventSourceRepository.findDueForImport(any()) } returns listOf(notYetDue).asFlow()

                service.tick()

                verify(exactly = 0) { importJobLauncher.launchScheduled(any()) }
            }

        /** BKA Theater's crawl delay makes a run 49 minutes long, and every other source waited for it (#7845). */
        @Test
        fun `a tick returns while a source still imports, and the next tick starts another source`() =
            runTest {
                val slow = source(id = 1L, slug = "slow")
                val other = source(id = 2L, slug = "other")
                val importService: EventImportService = mockk()
                coEvery { importService.importFromSource(slow, any()) } coAnswers { awaitCancellation() }
                coEvery { importService.importFromSource(other, any()) } returns
                    ImportResultResponse(sourceSlug = "other", imported = true, eventCount = 1)
                coEvery { eventSourceRepository.findDueForImport(any()) } returnsMany
                    listOf(listOf(slow).asFlow(), listOf(slow, other).asFlow())
                val launcher = ImportJobLauncher(importService, eventSourceRepository, Dispatchers.Unconfined)
                val scheduler = ScheduledImportService(eventSourceRepository, launcher, fixedClock)

                scheduler.tick()
                scheduler.tick()

                coVerify(exactly = 1) { importService.importFromSource(slow, any()) }
                coVerify(exactly = 1) { importService.importFromSource(other, any()) }
                launcher.destroy()
            }
    }
}
