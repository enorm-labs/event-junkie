package de.norm.events.scraper.maaya

import de.norm.events.scraper.ApiClient
import de.norm.events.scraper.ImportResult
import de.norm.events.scraper.fixtureText
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

class MaayaWebsiteImporterTest {
    private val apiClient: ApiClient = mockk()
    private val importer = MaayaWebsiteImporter(apiClient)
    private val sourceUrl = "https://maaya.de/wp-json/tribe/events/v1/events"

    @Test
    fun `imports the one page of the programme`() =
        runTest {
            coEvery { apiClient.fetchJson("$sourceUrl?per_page=50") } returns fixtureText("maaya/maaya-events.json")

            val result = importer.importEvents(sourceUrl).shouldBeInstanceOf<ImportResult.Success>()

            result.events shouldHaveSize 8
            result.etag.shouldBeNull()
            result.lastModified.shouldBeNull()
            result.complete shouldBe true
            coVerify(exactly = 1) { apiClient.fetchJson(any()) }
        }

    @Test
    fun `an empty programme is a success with no events`() =
        runTest {
            coEvery { apiClient.fetchJson("$sourceUrl?per_page=50") } returns """{"events": [], "total": 0, "total_pages": 0}"""

            importer
                .importEvents(sourceUrl)
                .shouldBeInstanceOf<ImportResult.Success>()
                .events
                .shouldBeEmpty()
        }
}
