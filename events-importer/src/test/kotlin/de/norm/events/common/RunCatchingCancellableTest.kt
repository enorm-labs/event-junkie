package de.norm.events.common

import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import io.github.oshai.kotlinlogging.KotlinLogging
import io.github.oshai.kotlinlogging.Level
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import ch.qos.logback.classic.Level as LogbackLevel

private val testLogger = KotlinLogging.logger {}

class RunCatchingCancellableTest {
    private lateinit var appender: ListAppender<ILoggingEvent>
    private lateinit var root: Logger

    @BeforeEach
    fun attachAppender() {
        root = LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME) as Logger
        appender = ListAppender<ILoggingEvent>().apply { start() }
        root.addAppender(appender)
    }

    @AfterEach
    fun detachAppender() {
        root.detachAppender(appender)
        appender.stop()
    }

    @Test
    fun `a value is a success`() {
        runCatchingCancellable { 42 } shouldBe Result.success(42)
    }

    @Test
    fun `an exception is a failure, as with runCatching`() {
        runCatchingCancellable { error("down") }.exceptionOrNull().shouldBeInstanceOf<IllegalStateException>()
    }

    @Test
    fun `a cancellation is rethrown, not caught`() {
        shouldThrow<CancellationException> { runCatchingCancellable { throw CancellationException("stop") } }
    }

    @Test
    fun `rethrowIfCancelled returns while the job is active`() =
        runTest {
            rethrowIfCancelled()
        }

    @Test
    fun `rethrowIfCancelled throws once the job is cancelled`() =
        runTest {
            var reachedAfter = false
            val job =
                launch {
                    cancel()
                    rethrowIfCancelled()
                    reachedAfter = true
                }
            job.join()
            reachedAfter shouldBe false
        }

    @Test
    fun `runScheduled returns the block's completion with nothing logged`() =
        runTest {
            var ran = false

            runScheduled(testLogger, "Orphan artist sweep failed") { ran = true }

            ran shouldBe true
            appender.list.shouldBeEmpty()
        }

    @Test
    fun `runScheduled logs a failure as one ERROR line naming the pass, and swallows it`() =
        runTest {
            runScheduled(testLogger, "Orphan artist sweep failed") { error("database gone") }

            val event = appender.list.single()
            event.level shouldBe LogbackLevel.ERROR
            event.formattedMessage shouldBe "Orphan artist sweep failed"
            event.throwableProxy.message shouldBe "database gone"
        }

    @Test
    fun `runScheduled logs at the level it is given`() =
        runTest {
            runScheduled(testLogger, "Could not refresh the gauges", Level.WARN) { error("database gone") }

            val event = appender.list.single()
            event.level shouldBe LogbackLevel.WARN
            event.formattedMessage shouldBe "Could not refresh the gauges"
            event.throwableProxy.message shouldBe "database gone"
        }

    @Test
    fun `runScheduled rethrows a cancellation, so the schedule is not kept alive by it`() =
        runTest {
            var reachedAfter = false
            val job =
                launch {
                    cancel()
                    runScheduled(testLogger, "Orphan artist sweep failed") { error("database gone") }
                    reachedAfter = true
                }
            job.join()
            reachedAfter shouldBe false
            appender.list.shouldBeEmpty()
        }

    @Test
    fun `runExclusive returns the block's value, logs nothing and frees the lock`() =
        runTest {
            val lock = Mutex()

            lock.runExclusive("Venue site check", testLogger) { 42 } shouldBe 42

            lock.isLocked shouldBe false
            appender.list.shouldBeEmpty()
        }

    @Test
    fun `runExclusive skips a held lock with one INFO line and leaves the lock to its holder`() =
        runTest {
            val lock = Mutex().apply { lock() }
            var ran = false

            lock.runExclusive("Transit stop import", testLogger, busy = "an import is already running") { ran = true }.shouldBeNull()

            ran shouldBe false
            lock.isLocked shouldBe true
            val event = appender.list.single()
            event.level shouldBe LogbackLevel.INFO
            event.formattedMessage shouldBe "Transit stop import skipped: an import is already running"
        }

    @Test
    fun `runExclusive logs a failure as one ERROR line, returns null and frees the lock`() =
        runTest {
            val lock = Mutex()

            lock
                .runExclusive<Int>("Artist popularity pass", testLogger, failure = "Artist popularity pass failed; the stored counts stay") {
                    error("ListenBrainz gone")
                }.shouldBeNull()

            lock.isLocked shouldBe false
            val event = appender.list.single()
            event.level shouldBe LogbackLevel.ERROR
            event.formattedMessage shouldBe "Artist popularity pass failed; the stored counts stay"
            event.throwableProxy.message shouldBe "ListenBrainz gone"
        }

    @Test
    fun `runExclusive rethrows a cancellation and still frees the lock`() =
        runTest {
            val lock = Mutex()
            var reachedAfter = false
            val job =
                launch {
                    cancel()
                    lock.runExclusive("Venue site check", testLogger) { error("database gone") }
                    reachedAfter = true
                }
            job.join()
            reachedAfter shouldBe false
            lock.isLocked shouldBe false
            appender.list.shouldBeEmpty()
        }

    @Test
    fun `launchLocked runs the block in the scope and frees the lock`() =
        runTest {
            val lock = Mutex()
            var ran = false

            launchLocked(lock, "Instagram pass", testLogger, ::IllegalStateException) { ran = true }.join()

            ran shouldBe true
            lock.isLocked shouldBe false
            appender.list.shouldBeEmpty()
        }

    @Test
    fun `launchLocked throws busy at once when the lock is held, and starts nothing`() =
        runTest {
            val lock = Mutex().apply { lock() }
            var ran = false

            shouldThrow<IllegalStateException> {
                launchLocked(lock, "Instagram pass", testLogger, { IllegalStateException("busy") }) { ran = true }
            }.message shouldBe "busy"

            ran shouldBe false
            lock.isLocked shouldBe true
        }

    @Test
    fun `launchLocked logs a failure as one ERROR line and frees the lock`() =
        runTest {
            val lock = Mutex()

            launchLocked(lock, "Instagram pass", testLogger, ::IllegalStateException) { error("token expired") }.join()

            lock.isLocked shouldBe false
            val event = appender.list.single()
            event.level shouldBe LogbackLevel.ERROR
            event.formattedMessage shouldBe "Instagram pass failed"
            event.throwableProxy.message shouldBe "token expired"
        }

    @Test
    fun `launchLocked logs a stray cancellation while its job runs on`() =
        runTest {
            val lock = Mutex()

            launchLocked(lock, "Instagram pass", testLogger, ::IllegalStateException) { throw CancellationException("a future's") }.join()

            lock.isLocked shouldBe false
            appender.list.single().formattedMessage shouldBe "Instagram pass failed"
        }

    @Test
    fun `launchLocked logs nothing when its job is cancelled, and frees the lock`() =
        runTest {
            val lock = Mutex()
            val job =
                launchLocked(lock, "Instagram pass", testLogger, ::IllegalStateException) {
                    awaitCancellation()
                }
            testScheduler.runCurrent()
            job.cancel()
            job.join()

            lock.isLocked shouldBe false
            appender.list.shouldBeEmpty()
        }

    @Test
    fun `tryWithLock returns the block's value and frees the lock`() {
        val lock = Mutex()
        var busy = false

        lock.tryWithLock({ busy = true }) { 42 } shouldBe 42

        busy shouldBe false
        lock.isLocked shouldBe false
    }

    @Test
    fun `tryWithLock calls onBusy instead of the block when the lock is held`() {
        val lock = Mutex().apply { tryLock() }
        var busy = false
        var ran = false

        lock.tryWithLock({ busy = true }) { ran = true }.shouldBeNull()

        busy shouldBe true
        ran shouldBe false
        lock.isLocked shouldBe true
    }

    @Test
    fun `tryWithLock lets a failure escape and still frees the lock`() {
        val lock = Mutex()

        shouldThrow<IllegalStateException> { lock.tryWithLock({}) { error("budget read failed") } }

        lock.isLocked shouldBe false
    }
}
