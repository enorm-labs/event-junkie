package de.norm.events.enrichment

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TestTimeSource

class LookupBackoffTest {
    private val clock = TestTimeSource()
    private val backoff = LookupBackoff(clock)

    @Test
    fun `a row nobody failed for is due`() {
        backoff.isDue(1) shouldBe true
        backoff.waiting shouldBe 0
    }

    @Test
    fun `each failure doubles the wait, up to the cap`() {
        val waits = (1..9).map { backoff.failed(1) }

        waits.take(4) shouldBe listOf(5.minutes, 10.minutes, 20.minutes, 40.minutes)
        waits.last() shouldBe LookupBackoff.CAP
    }

    @Test
    fun `a failed row is due once its wait has passed`() {
        backoff.failed(1)
        clock += 4.minutes
        backoff.isDue(1) shouldBe false
        backoff.isDue(2) shouldBe true

        clock += 1.minutes
        backoff.isDue(1) shouldBe true
    }

    @Test
    fun `a row waits from its first failure until a success, so its next failure is a retry (#7327)`() {
        backoff.isWaiting(1) shouldBe false

        backoff.failed(1)
        clock += 1.hours
        backoff.isWaiting(1) shouldBe true

        backoff.succeeded(1)
        backoff.isWaiting(1) shouldBe false
    }

    @Test
    fun `a success forgets the row, so its next failure waits one tick again`() {
        repeat(3) { backoff.failed(1) }

        backoff.succeeded(1)

        backoff.waiting shouldBe 0
        backoff.isDue(1) shouldBe true
        backoff.failed(1) shouldBe LookupBackoff.START
    }
}
