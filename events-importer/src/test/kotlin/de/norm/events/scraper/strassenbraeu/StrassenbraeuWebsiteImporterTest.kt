package de.norm.events.scraper.strassenbraeu

import de.norm.events.scraper.ApiClient
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.ImportResult
import de.norm.events.scraper.fixtureText
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Instant
import java.time.ZoneId

class StrassenbraeuWebsiteImporterTest {
    private val apiClient: ApiClient = mockk()
    private val taproom = StrassenbraeuTaproomWebsiteImporter(apiClient, CLOCK)
    private val ausschank2 = StrassenbraeuAusschank2WebsiteImporter(apiClient, CLOCK)

    @Test
    fun `both bars read the same feed, and each keeps its own events`() =
        runTest {
            coEvery { apiClient.fetchJson(REQUEST) } returns fixtureText("strassenbraeu/strassenbraeu-upcoming-events.json")

            val kreuzberg = ausschank2.importEvents(FEED)
            val ostkreuz = taproom.importEvents(FEED)

            kreuzberg.shouldBeInstanceOf<ImportResult.Success>()
            kreuzberg.events.single().title shouldBe "Jazz Jam am Görli"
            kreuzberg.etag shouldBe null
            ostkreuz.shouldBeInstanceOf<ImportResult.Success>()
            ostkreuz.events.shouldBeEmpty()
            ausschank2.eventSource shouldBe EventSource.STRASSENBRAEU_AUSSCHANK_2
            taproom.eventSource shouldBe EventSource.STRASSENBRAEU_TAPROOM
        }

    @Test
    fun `an empty collection is an empty success`() =
        runTest {
            coEvery { apiClient.fetchJson(REQUEST) } returns """{"products":[]}"""

            val result = taproom.importEvents(FEED)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events.shouldBeEmpty()
        }

    private companion object {
        const val FEED = "https://strassenbraeu.de/collections/upcoming-events/products.json"
        const val REQUEST = "$FEED?limit=250"
        val CLOCK: Clock = Clock.fixed(Instant.parse("2026-12-29T12:00:00Z"), ZoneId.of("Europe/Berlin"))
    }
}
