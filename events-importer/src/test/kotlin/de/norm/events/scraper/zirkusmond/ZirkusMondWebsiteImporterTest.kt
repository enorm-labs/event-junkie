package de.norm.events.scraper.zirkusmond

import de.norm.events.scraper.ApiClient
import de.norm.events.scraper.HttpFetchException
import de.norm.events.scraper.ImportResult
import de.norm.events.scraper.fixtureText
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

class ZirkusMondWebsiteImporterTest {
    private val apiClient: ApiClient = mockk()
    private val importer = ZirkusMondWebsiteImporter(apiClient)
    private val listUrl = "https://zirkusmond.de/api/shows/"

    @BeforeEach
    fun setUp() {
        coEvery { apiClient.fetchJson(listUrl) } returns fixtureText("zirkusmond/zirkusmond-shows.json")
        coEvery { apiClient.fetchJson(match { it != listUrl }) } answers {
            val id = firstArg<String>().substringAfterLast('/')
            if (id in setOf("370", "376", "378", "381")) {
                fixtureText("zirkusmond/zirkusmond-show-$id.json")
            } else {
                throw HttpFetchException(404, firstArg())
            }
        }
    }

    @Test
    fun `reads each listed show and keeps the others when one fails`() =
        runTest {
            val result = importer.importEvents(listUrl)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events.size shouldBe 6
            result.events.map { it.sourceUrl }.toSet() shouldBe
                setOf(370, 376, 378, 381).map { "https://zirkusmond.de/shows/$it" }.toSet()
            result.complete shouldBe false
        }
}
