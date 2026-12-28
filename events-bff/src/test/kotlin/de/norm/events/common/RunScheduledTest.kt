package de.norm.events.common

import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import io.github.oshai.kotlinlogging.KotlinLogging
import io.github.oshai.kotlinlogging.Level
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import ch.qos.logback.classic.Level as LogbackLevel

private val testLogger = KotlinLogging.logger {}

class RunScheduledTest {
    private val logback = LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME) as Logger
    private val appender = ListAppender<ILoggingEvent>()

    @BeforeEach
    fun attach() {
        appender.start()
        logback.addAppender(appender)
    }

    @AfterEach
    fun detach() {
        logback.detachAppender(appender)
        appender.stop()
    }

    @Test
    fun `runs the block with nothing logged`() =
        runTest {
            var ran = false

            runScheduled(testLogger, "Reminders failed") { ran = true }

            ran shouldBe true
            appender.list.shouldBeEmpty()
        }

    @Test
    fun `logs a failure as one WARN line with the exception, and swallows it`() =
        runTest {
            runScheduled(testLogger, "Reminders failed") { error("database gone") }

            val event = appender.list.single()
            event.level shouldBe LogbackLevel.WARN
            event.formattedMessage shouldBe "Reminders failed"
            event.throwableProxy.message shouldBe "database gone"
        }

    @Test
    fun `logs at the level it is given`() =
        runTest {
            runScheduled(testLogger, "Counter retention failed", Level.ERROR) { error("database gone") }

            appender.list.single().level shouldBe LogbackLevel.ERROR
        }

    @Test
    fun `calls onFailure on a failure only`() =
        runTest {
            var failures = 0

            runScheduled(testLogger, "Watch conversion failed", onFailure = { failures++ }) {}
            runScheduled(testLogger, "Watch conversion failed", onFailure = { failures++ }) { error("database gone") }

            failures shouldBe 1
        }

    @Test
    fun `logs a stray cancellation while the job runs on`() =
        runTest {
            runScheduled(testLogger, "Weather failed") { throw CancellationException("a future's") }

            appender.list.single().formattedMessage shouldBe "Weather failed"
        }

    @Test
    fun `rethrows the cancellation of its own job, with nothing logged`() =
        runTest {
            var reachedAfter = false
            val job =
                launch {
                    cancel()
                    runScheduled(testLogger, "Reminders failed") { error("database gone") }
                    reachedAfter = true
                }
            job.join()
            reachedAfter shouldBe false
            appender.list.shouldBeEmpty()
        }
}
