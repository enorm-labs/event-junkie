package de.norm.events.musicbrainz

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class RateLimitWhoTest {
    @Test
    fun `names the limit, and nothing without the header`() {
        rateLimitWho("global") shouldBe " (X-RateLimit-Who: global)"
        rateLimitWho(null) shouldBe ""
        rateLimitWho("") shouldBe ""
    }

    @Test
    fun `keeps only a short token of a value from outside`() {
        rateLimitWho("search-shed\r\nFAKE line") shouldBe " (X-RateLimit-Who: search-shedFAKEline)"
        rateLimitWho("x".repeat(100)) shouldBe " (X-RateLimit-Who: ${"x".repeat(32)})"
    }
}
