package de.norm.events.scraper.planetarium

import de.norm.events.scraper.ApiClient
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.ImportResult
import de.norm.events.scraper.fixtureDocument
import de.norm.events.scraper.fixtureText
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldStartWith
import io.kotest.matchers.types.shouldBeInstanceOf
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test

/** Unit tests for the Planetarium importers, with the saved views and pages behind mocked fetchers. */
class PlanetariumWebsiteImporterTest {
    private val apiClient: ApiClient = mockk()
    private val htmlFetcher: HtmlFetcher = mockk()

    @Test
    fun `importEvents joins both views and reads each production's page once`() =
        runTest {
            coEvery { apiClient.fetchJson(DATES) } returns fixtureText("planetarium/planetarium-event-dates.json")
            coEvery { apiClient.fetchJson(PAGES) } returns fixtureText("planetarium/planetarium-event-pages.json")
            coEvery { htmlFetcher.fetchDocument(any()) } answers { Jsoup.parse("<main></main>", firstArg<String>()) }
            coEvery { htmlFetcher.fetchDocument(KAI) } returns fixtureDocument("planetarium/planetarium-kai-schumacher-metamorphoses.html", KAI)
            coEvery { htmlFetcher.fetchDocument(DARK_SIDE) } returns fixtureDocument("planetarium/planetarium-dark-side-of-the-moon.html", DARK_SIDE)
            coEvery { htmlFetcher.fetchDocument(DARK_SIDE_EN) } returns
                fixtureDocument("planetarium/planetarium-dark-side-of-the-moon-en.html", DARK_SIDE_EN)

            val result = ZeissGrossplanetariumWebsiteImporter(apiClient, htmlFetcher).importEvents(LISTING)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events shouldHaveSize 46
            result.events.single { it.sourceUrl == KAI }.eventType shouldBe "CONCERT"
            val darkSide = result.events.filter { it.sourceUrl == DARK_SIDE }
            darkSide.map { it.eventType }.toSet() shouldBe setOf("SHOW")
            darkSide.first().descriptionAlt.orEmpty() shouldStartWith "The legendary concept album"
            result.events.first { it.title == "Bébé Symphonique" }.detailUnavailable shouldBe true
            coVerify(exactly = 1) { htmlFetcher.fetchDocument(DARK_SIDE) }
        }

    @Test
    fun `an empty feed is an empty success`() =
        runTest {
            coEvery { apiClient.fetchJson(any()) } returns "[]"

            val result = HelleumIiWebsiteImporter(apiClient, htmlFetcher).importEvents(LISTING)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events.shouldBeEmpty()
        }

    private companion object {
        const val LISTING = "https://www.planetarium.berlin/tickets"
        const val DATES = "https://www.planetarium.berlin/rest_event_dates?_format=json"
        const val PAGES = "https://www.planetarium.berlin/rest_event_pages?_format=json"
        const val KAI = "https://www.planetarium.berlin/veranstaltungen/kai-schumacher-metamorphoses"
        const val DARK_SIDE = "https://www.planetarium.berlin/veranstaltungen/pink-floyd-dark-side-moon-50years"
        const val DARK_SIDE_EN = "https://www.planetarium.berlin/en/events/dark-side-moon-planetarium-experience"
    }
}
