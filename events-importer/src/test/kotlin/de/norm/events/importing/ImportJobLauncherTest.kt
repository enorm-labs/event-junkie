package de.norm.events.importing

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory

/**
 * The launcher's scope is built from the injected dispatcher; using
 * [Dispatchers.Unconfined] makes the fire-and-forget `launch` run eagerly to
 * completion, so the delegated [EventImportService] call can be verified.
 */
class ImportJobLauncherTest {
    private val eventImportService: EventImportService = mockk(relaxed = true)
    private val eventSourceRepository: EventSourceRepository = mockk()

    private val launcher =
        ImportJobLauncher(
            eventImportService = eventImportService,
            eventSourceRepository = eventSourceRepository,
            ioDispatcher = Dispatchers.Unconfined
        )

    @Test
    fun `triggerImportAll launches a background import of all sources`() {
        launcher.triggerImportAll()
        coVerify(timeout = TIMEOUT_MS) { eventImportService.importAll() }
    }

    @Test
    fun `triggerImportBySlug launches a background import of the resolved source`() =
        runTest {
            val source = mockk<EventSourceEntity>()
            coEvery { eventSourceRepository.findBySlug("privatclub") } returns source
            coEvery { eventImportService.importFromSource(source) } returns
                ImportResultResponse(sourceSlug = "privatclub", imported = true, eventCount = 3)

            launcher.triggerImportBySlug("privatclub")

            coVerify(timeout = TIMEOUT_MS) { eventImportService.importFromSource(source, force = false) }
        }

    @Test
    fun `a forced trigger hands the flag to the import`() =
        runTest {
            val source = mockk<EventSourceEntity>()
            coEvery { eventSourceRepository.findBySlug("privatclub") } returns source
            coEvery { eventImportService.importFromSource(source, force = true) } returns
                ImportResultResponse(sourceSlug = "privatclub", imported = true, eventCount = 3)

            launcher.triggerImportBySlug("privatclub", force = true)

            coVerify(timeout = TIMEOUT_MS) { eventImportService.importFromSource(source, force = true) }
        }

    /** A cancelled future's exception, while the job runs on, is a failed import with a line, not a silent stop (#3541). */
    @Test
    fun `a stray cancellation is logged as a failed import`() =
        runTest {
            val source = mockk<EventSourceEntity>()
            coEvery { eventSourceRepository.findBySlug("privatclub") } returns source
            coEvery { eventImportService.importFromSource(source, any()) } throws CancellationException("a cancelled future")
            val logger = LoggerFactory.getLogger(ImportJobLauncher::class.java) as Logger
            val appender = ListAppender<ILoggingEvent>().apply { start() }
            logger.addAppender(appender)
            try {
                launcher.triggerImportBySlug("privatclub")
            } finally {
                logger.detachAppender(appender)
            }

            val failure = appender.list.single { it.level == Level.ERROR }
            failure.formattedMessage shouldBe "Background import for source 'privatclub' failed"
            failure.throwableProxy.message shouldBe "a cancelled future"
        }

    @Test
    fun `triggerImportBySlug throws for an unknown slug and launches nothing`() =
        runTest {
            coEvery { eventSourceRepository.findBySlug("nope") } returns null

            shouldThrow<EventSourceNotFoundException> { launcher.triggerImportBySlug("nope") }

            coVerify(exactly = 0) { eventImportService.importFromSource(any(), any()) }
        }

    @Test
    fun `destroy cancels the scope`() {
        // Smoke test: destroy must not throw and leaves the launcher unusable for new jobs.
        launcher.destroy()
    }

    /** The closing write must land before Spring destroys the R2DBC pool (#2286). */
    @Test
    fun `destroy waits for a cancelled run to record its status`() =
        runTest {
            val source = mockk<EventSourceEntity>()
            val importing = CompletableDeferred<Unit>()
            var recorded = false
            coEvery { eventSourceRepository.findBySlug("privatclub") } returns source
            coEvery { eventImportService.importFromSource(source, any()) } coAnswers {
                try {
                    importing.complete(Unit)
                    awaitCancellation()
                } finally {
                    withContext(NonCancellable) {
                        delay(CLOSING_WRITE_MS)
                        recorded = true
                    }
                }
            }
            val launcher = ImportJobLauncher(eventImportService, eventSourceRepository, Dispatchers.Default)

            launcher.triggerImportBySlug("privatclub")
            importing.await()
            launcher.destroy()

            recorded shouldBe true
        }

    @Test
    fun `a scheduled source starts again only after its run ended`() =
        runTest {
            val source = scheduledSource(1L)
            val gate = CompletableDeferred<ImportResultResponse>()
            coEvery { eventImportService.importFromSource(source, any()) } coAnswers { gate.await() }

            launcher.launchScheduled(listOf(source)) shouldBe listOf(source)
            launcher.launchScheduled(listOf(source)) shouldBe emptyList()
            gate.complete(ImportResultResponse(sourceSlug = source.slug, imported = true, eventCount = 1))

            launcher.launchScheduled(listOf(source)) shouldBe listOf(source)
        }

    @Test
    fun `a scheduled source starts again after its run failed or was cancelled`() =
        runTest {
            val source = scheduledSource(1L)
            coEvery { eventImportService.importFromSource(source, any()) } throws IllegalStateException("broken") andThenThrows
                CancellationException("a cancelled future")

            repeat(3) { launcher.launchScheduled(listOf(source)) shouldBe listOf(source) }
        }

    @Test
    fun `destroy waits for a cancelled scheduled run to record its status`() =
        runTest {
            val source = scheduledSource(1L)
            val importing = CompletableDeferred<Unit>()
            var recorded = false
            coEvery { eventImportService.importFromSource(source, any()) } coAnswers {
                try {
                    importing.complete(Unit)
                    awaitCancellation()
                } finally {
                    withContext(NonCancellable) {
                        delay(CLOSING_WRITE_MS)
                        recorded = true
                    }
                }
            }
            val launcher = ImportJobLauncher(eventImportService, eventSourceRepository, Dispatchers.Default)

            launcher.launchScheduled(listOf(source))
            importing.await()
            launcher.destroy()

            recorded shouldBe true
        }

    private fun scheduledSource(id: Long) =
        EventSourceEntity(id = id, venueId = 1L, name = "Source", slug = "source-$id", url = "https://example.com", sourceType = "CASSIOPEIA")

    private companion object {
        private const val CLOSING_WRITE_MS = 200L

        private const val TIMEOUT_MS = 1000L
    }
}
