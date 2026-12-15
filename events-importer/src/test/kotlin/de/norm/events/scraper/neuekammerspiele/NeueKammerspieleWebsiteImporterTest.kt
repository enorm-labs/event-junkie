package de.norm.events.scraper.neuekammerspiele

import de.norm.events.scraper.ApiClient
import de.norm.events.scraper.HttpFetchException
import de.norm.events.scraper.ImportResult
import de.norm.events.scraper.fixtureText
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

class NeueKammerspieleWebsiteImporterTest {
    private val apiClient: ApiClient = mockk()
    private val importer = NeueKammerspieleWebsiteImporter(apiClient)
    private val sourceUrl = "https://neuekammerspiele.de/wp-json/tribe/events/v1/events"
    private val firstPageUrl = "$sourceUrl?per_page=50"
    private val secondPageUrl =
        "https://neuekammerspiele.de/wp-json/tribe/events/v1/events/?per_page=50&start_date=2026-12-14+00%3A00%3A00" +
            "&end_date=2028-12-14+23%3A59%3A59&status=publish&page=2"

    @BeforeEach
    fun setUp() {
        coEvery { apiClient.fetchJson(firstPageUrl) } returns fixtureText("neuekammerspiele/neuekammerspiele-events.json")
        coEvery { apiClient.fetchJson(secondPageUrl) } returns fixtureText("neuekammerspiele/neuekammerspiele-events-2.json")
    }

    @Test
    fun `follows the cursor to the second page and keeps the stage programme without the announced placeholder`() =
        runTest {
            val result = importer.importEvents(sourceUrl)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events shouldHaveSize 24
            result.events.map { it.sourceId } shouldNotContain "neue_kammerspiele:foyerkonzert-3-3"
            result.complete shouldBe true
            result.etag.shouldBeNull()
            result.lastModified.shouldBeNull()
            coVerify(exactly = 2) { apiClient.fetchJson(any()) }
        }

    @Test
    fun `fails the import when the first page fails`() =
        runTest {
            coEvery { apiClient.fetchJson(firstPageUrl) } throws HttpFetchException(503, firstPageUrl)

            shouldThrow<HttpFetchException> { importer.importEvents(sourceUrl) }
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
