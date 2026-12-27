package de.norm.events.scraper.alteschule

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

class AlteSchuleWebsiteImporterTest {
    private val apiClient: ApiClient = mockk()
    private val importer = AlteSchuleWebsiteImporter(apiClient)
    private val url = "https://www.alte-schule-woltersdorf.de/events/category/veranstaltungen/"
    private val feed = "https://www.alte-schule-woltersdorf.de/events/category/veranstaltungen/feed/eo-events/"

    @Test
    fun `reads the category's feed in place of the category page`() =
        runTest {
            coEvery { apiClient.fetchJson(feed) } returns fixtureText("alteschule/alte-schule-veranstaltungen.ics")

            val result = importer.importEvents(url)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events shouldHaveSize 10
            coVerify(exactly = 1) { apiClient.fetchJson(feed) }
        }
}
