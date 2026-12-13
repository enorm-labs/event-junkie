package de.norm.events.scraper.parkdeck

import de.norm.events.scraper.ApiClient
import de.norm.events.scraper.ImportResult
import de.norm.events.scraper.fixtureText
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.types.shouldBeInstanceOf
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

class ParkdeckWebsiteImporterTest {
    private val apiClient: ApiClient = mockk()
    private val importer = ParkdeckWebsiteImporter(apiClient)

    @Test
    fun `importEvents reads the configured feed verbatim`() =
        runTest {
            coEvery { apiClient.fetchJson(FEED_URL) } returns fixtureText("parkdeck/parkdeck-events.json")

            val result = importer.importEvents(FEED_URL)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events shouldHaveSize 16
            coVerify(exactly = 1) { apiClient.fetchJson(FEED_URL) }
        }

    @Test
    fun `an empty feed is an empty success`() =
        runTest {
            coEvery { apiClient.fetchJson(any()) } returns """{"timestamp":1797194425,"data":[]}"""

            val result = importer.importEvents(FEED_URL)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events shouldHaveSize 0
        }

    private companion object {
        const val FEED_URL = "https://www.parkdeck-potsdam.de/api/events/"
    }
}
