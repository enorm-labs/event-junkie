package de.norm.events.scraper.scala

import de.norm.events.scraper.ApiClient
import de.norm.events.scraper.ImportResult
import de.norm.events.scraper.fixtureText
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.types.shouldBeInstanceOf
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

class ScalaWebsiteImporterTest {
    private val apiClient: ApiClient = mockk()
    private val importer = ScalaWebsiteImporter(apiClient)
    private val base = "https://api.cineamo.com/cinemas/1329"

    @Test
    fun `reads the future showings and the contents from the cinema's API base`() =
        runTest {
            coEvery { apiClient.fetchJson("$base/showings-future?perPage=100") } returns fixtureText("scala/scala-showings-future.json")
            coEvery { apiClient.fetchJson("$base/contents?perPage=100") } returns fixtureText("scala/scala-contents.json")

            val result = importer.importEvents("$base/")

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events shouldHaveSize 12
        }
}
