package de.norm.events.scraper.cosmiccomedy

import de.norm.events.event.EventType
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
import java.time.LocalDate

/**
 * Unit tests for [CosmicComedyWebsiteImporter].
 *
 * Uses static JSON fixtures and a mocked [ApiClient] for deterministic, offline-safe testing
 * without real HTTP requests.
 */
class CosmicComedyWebsiteImporterTest {
    private lateinit var importer: CosmicComedyWebsiteImporter
    private val apiClient: ApiClient = mockk()
    private val sourceUrl = "https://comedyclubberlin.com/wp-json/tribe/events/v1/events"
    private val firstPageUrl = "$sourceUrl?per_page=50"

    /** The cursor the first fixture page hands back, which the importer must follow verbatim. */
    private val secondPageUrl: String by lazy {
        CosmicComedyApiScraper().scrapePage(fixtureText("cosmiccomedy/cosmiccomedy-events-page1.json")).nextPageUrl!!
    }

    @BeforeEach
    fun setUp() {
        importer = CosmicComedyWebsiteImporter(apiClient)
        coEvery { apiClient.fetchJson(firstPageUrl) } returns fixtureText("cosmiccomedy/cosmiccomedy-events-page1.json")
        coEvery { apiClient.fetchJson(secondPageUrl) } returns fixtureText("cosmiccomedy/cosmiccomedy-events-page2.json")
    }

    @Test
    fun `importEvents walks the API's cursor to the end of the programme`() =
        runTest {
            val result = importer.importEvents(sourceUrl)
            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events shouldHaveSize 57

            coVerify(exactly = 1) { apiClient.fetchJson(firstPageUrl) }
            coVerify(exactly = 1) { apiClient.fetchJson(secondPageUrl) }
            coVerify(exactly = 2) { apiClient.fetchJson(any()) }
        }

    @Test
    fun `importEvents maps the events it collected`() =
        runTest {
            val result = importer.importEvents(sourceUrl)
            result.shouldBeInstanceOf<ImportResult.Success>()
            val friday = result.events.first { it.sourceId == "cosmic_comedy:comedy-pizza-and-shots-showcase-friday-17" }

            friday.title shouldBe "Comedy, Pizza and Shots – SHOWCASE FRIDAY"
            friday.eventType shouldBe EventType.COMEDY.name
            friday.eventDate shouldBe LocalDate.of(2026, 8, 7)
            friday.pricePresale.shouldBeNull()
        }

    @Test
    fun `importEvents stops at a page it cannot parse rather than looping`() =
        runTest {
            coEvery { apiClient.fetchJson(firstPageUrl) } returns "not json at all"

            val result = importer.importEvents(sourceUrl)
            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events shouldHaveSize 0
            coVerify(exactly = 1) { apiClient.fetchJson(any()) }
        }
}
