package de.norm.events.scraper.hausdersinne

import de.norm.events.scraper.ApiClient
import de.norm.events.scraper.ImportResult
import de.norm.events.scraper.fixtureText
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

class HausDerSinneWebsiteImporterTest {
    private val apiClient: ApiClient = mockk()
    private val importer = HausDerSinneWebsiteImporter(apiClient)
    private val sourceUrl = "https://hausdersinne-berlin.de/wp-json/tribe/events/v1/events"
    private val firstPageUrl = "$sourceUrl?per_page=50"

    @BeforeEach
    fun setUp() {
        coEvery { apiClient.fetchJson(firstPageUrl) } returns fixtureText("hausdersinne/hausdersinne-events.json")
    }

    @Test
    fun `imports the one page the programme fills`() =
        runTest {
            val result = importer.importEvents(sourceUrl)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events shouldHaveSize 17
            result.complete shouldBe true
            result.etag.shouldBeNull()
            result.lastModified.shouldBeNull()
            coVerify(exactly = 1) { apiClient.fetchJson(any()) }
        }

    @Test
    fun `returns no events for an empty programme`() =
        runTest {
            coEvery { apiClient.fetchJson(firstPageUrl) } returns """{"events":[],"total":0,"total_pages":0}"""

            val result = importer.importEvents(sourceUrl)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events shouldHaveSize 0
        }
}
