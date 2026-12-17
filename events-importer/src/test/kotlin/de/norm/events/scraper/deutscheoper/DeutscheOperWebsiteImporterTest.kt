package de.norm.events.scraper.deutscheoper

import de.norm.events.scraper.ApiClient
import de.norm.events.scraper.ImportResult
import de.norm.events.scraper.fixtureText
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Instant
import java.time.ZoneId

class DeutscheOperWebsiteImporterTest {
    private val apiClient: ApiClient = mockk()
    private val clock = Clock.fixed(Instant.parse("2026-12-17T12:00:00Z"), ZoneId.of("Europe/Berlin"))
    private val importer = DeutscheOperWebsiteImporter(apiClient, clock)

    @Test
    fun `walks the calendar's pages from today until the last`() =
        runTest {
            PAGES.forEachIndexed { index, name ->
                coEvery { apiClient.fetchJson(page(index + 1)) } returns fixtureText("deutscheoper/deutscheoper-calendar-$name.json")
            }

            val result = importer.importEvents(URL)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events shouldHaveSize 7
            result.complete shouldBe true
            coVerify(exactly = 4) { apiClient.fetchJson(any()) }
        }

    @Test
    fun `a later page that fails keeps the pages read and marks the run incomplete`() =
        runTest {
            coEvery { apiClient.fetchJson(page(1)) } returns fixtureText("deutscheoper/deutscheoper-calendar-club-nights.json")
            coEvery { apiClient.fetchJson(page(2)) } returns "Internal Server Error"

            val result = importer.importEvents(URL)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events shouldHaveSize 3
            result.complete shouldBe false
        }

    @Test
    fun `an empty calendar is an empty success`() =
        runTest {
            coEvery { apiClient.fetchJson(page(1)) } returns """{"Pager":{"IsLastPage":true},"EventOverview":[]}"""

            val result = importer.importEvents(URL)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events.shouldBeEmpty()
        }

    private companion object {
        const val URL = "https://deutscheoperberlin.de/de_DE/calendar"
        val PAGES = listOf("ctm", "club-nights", "workshop", "last")

        fun page(n: Int): String = "https://deutscheoperberlin.de/de_DE/event.json?current_page=calendar&location=alle&category=alle&date_from=2026-12-17&p=$n"
    }
}
