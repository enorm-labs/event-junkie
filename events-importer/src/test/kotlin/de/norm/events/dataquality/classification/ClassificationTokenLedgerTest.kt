package de.norm.events.dataquality.classification

import de.norm.events.BaseControllerTest
import de.norm.events.ai.TokenUsage
import io.kotest.matchers.shouldBe
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.data.r2dbc.core.R2dbcEntityTemplate
import org.springframework.r2dbc.core.await
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

/** The gauge across a month change (#5807). Months far from today, so other tests' usage rows do not count. */
class ClassificationTokenLedgerTest : BaseControllerTest() {
    @Autowired
    private lateinit var template: R2dbcEntityTemplate

    private val clock = MovingClock(Instant.parse("2030-01-31T23:59:00Z"))
    private val registry = SimpleMeterRegistry()
    private lateinit var ledger: ClassificationTokenLedger

    @BeforeEach
    fun setUp(): Unit =
        runBlocking {
            template.databaseClient
                .sql("DELETE FROM events.event_classification_usage WHERE month_start IN ('2030-01-01', '2030-02-01')")
                .await()
            ledger = ClassificationTokenLedger(template, ClassificationProperties(enabled = true), registry, clock)
        }

    @Test
    fun `the refresh drops the gauge to the new month's total after midnight UTC on the 1st`(): Unit =
        runBlocking {
            ledger.record(TokenUsage(2_000, 500))
            gauge() shouldBe 2_500.0

            clock.current = Instant.parse("2030-02-01T00:01:00Z")
            gauge() shouldBe 2_500.0
            ledger.refreshGauge()
            gauge() shouldBe 0.0

            ledger.record(TokenUsage(100, 20))
            ledger.refreshGauge()
            gauge() shouldBe 120.0
        }

    private fun gauge(): Double = registry.get(ClassificationTokenLedger.TOKENS_GAUGE).gauge().value()

    private class MovingClock(
        var current: Instant
    ) : Clock() {
        override fun getZone(): ZoneId = ZoneOffset.UTC

        override fun withZone(zone: ZoneId?): Clock = this

        override fun instant(): Instant = current
    }
}
