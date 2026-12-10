package de.norm.events.common

import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import java.time.Instant
import ch.qos.logback.classic.Level as LogbackLevel

class LastSuccessGaugeTest {
    private val registry = SimpleMeterRegistry()
    private val gauge = LastSuccessGauge(registry, NAME)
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

    private fun value() = registry.get(NAME).gauge().value()

    @Test
    fun `the gauge reads 0 before the first pass`() {
        value() shouldBe 0.0
    }

    @Test
    fun `a pass stamps its epoch second, also an earlier one`() {
        gauge.markSucceeded(LATER)
        gauge.markSucceeded(EARLIER)

        value() shouldBe EARLIER.epochSecond.toDouble()
    }

    @Test
    fun `a seed keeps a pass that finished first`() {
        gauge.markSucceeded(LATER)
        gauge.seed(EARLIER)

        value() shouldBe LATER.epochSecond.toDouble()
    }

    @Test
    fun `a seed starts the age`() {
        gauge.seed(EARLIER)

        value() shouldBe EARLIER.epochSecond.toDouble()
    }

    @Test
    fun `seedFrom seeds from the newest stored pass and says so`() =
        runTest {
            gauge.seedFrom(JOB) { EARLIER }

            value() shouldBe EARLIER.epochSecond.toDouble()
            val event = appender.list.single()
            event.level shouldBe LogbackLevel.INFO
            event.formattedMessage shouldBe "Nightly sweep gauge seeded from 2026-11-01T03:00:00Z"
        }

    @Test
    fun `seedFrom leaves the gauge at 0 when nothing is stored yet`() =
        runTest {
            gauge.seedFrom(JOB) { null }

            value() shouldBe 0.0
            val event = appender.list.single()
            event.level shouldBe LogbackLevel.INFO
            event.formattedMessage shouldBe "Nightly sweep gauge not seeded: nothing stored yet"
        }

    @Test
    fun `seedFrom swallows a failing store with one WARN carrying the exception`() =
        runTest {
            gauge.seedFrom(JOB) { error("database gone") }

            value() shouldBe 0.0
            val event = appender.list.single()
            event.level shouldBe LogbackLevel.WARN
            event.formattedMessage shouldBe "Nightly sweep gauge not seeded"
            event.throwableProxy.message shouldBe "database gone"
        }

    @Test
    fun `seedFrom rethrows a cancellation instead of logging it`() =
        runTest {
            var reachedAfter = false
            val job =
                launch {
                    cancel()
                    gauge.seedFrom(JOB) { error("database gone") }
                    reachedAfter = true
                }
            job.join()

            reachedAfter shouldBe false
            value() shouldBe 0.0
            appender.list.shouldBeEmpty()
        }

    private companion object {
        const val NAME = "test.pass.last_success"
        const val JOB = "Nightly sweep"
        val EARLIER: Instant = Instant.parse("2026-11-01T03:00:00Z")
        val LATER: Instant = Instant.parse("2026-11-02T03:00:00Z")
    }
}
