package de.norm.events.scraper.pirschheide

import de.norm.events.scraper.ApiClient
import de.norm.events.scraper.FetchResult
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.ImportResult
import de.norm.events.scraper.ScrapedField
import de.norm.events.scraper.fixtureDocument
import de.norm.events.scraper.fixtureText
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test

class PirschheideWebsiteImporterTest {
    private val htmlFetcher: HtmlFetcher = mockk()
    private val apiClient: ApiClient = mockk()
    private val importer = PirschheideWebsiteImporter(htmlFetcher, apiClient)

    @Test
    fun `importEvents joins the product feed by handle`() =
        runTest {
            servesListing()
            coEvery { apiClient.fetchJson(FEED) } returns fixtureText("pirschheide/pirschheide-products.json")

            val result = importer.importEvents(LISTING)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events shouldHaveSize 8
            result.events.single { it.sourceUrl.endsWith("/bassdam-v6") }.ticketUrl shouldBe "https://events.clubkit.app/bassdam-bassdamv6-884"
            val frauentag = result.events.single { it.sourceUrl.endsWith("/frauentag-party-2027") }
            frauentag.description.shouldNotBeNull()
            frauentag.ticketUrl shouldBe frauentag.sourceUrl
        }

    @Test
    fun `a failed feed keeps the listing's rows and flags them, so the stored text stays`() =
        runTest {
            servesListing()
            coEvery { apiClient.fetchJson(FEED) } throws IllegalStateException("HTTP 503")

            val result = importer.importEvents(LISTING)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events shouldHaveSize 8
            result.events.all { it.detailUnavailable && it.detailPageOwns == setOf(ScrapedField.DESCRIPTION) } shouldBe true
        }

    @Test
    fun `an empty listing is an empty success and reads no feed`() =
        runTest {
            coEvery { htmlFetcher.fetch(LISTING, any(), any(), any()) } returns
                FetchResult.Success(document = Jsoup.parse("<main></main>", LISTING), etag = null, lastModified = null)

            val result = importer.importEvents(LISTING)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events.shouldBeEmpty()
            coVerify(exactly = 0) { apiClient.fetchJson(any()) }
        }

    private fun servesListing() {
        coEvery { htmlFetcher.fetch(LISTING, any(), any(), any()) } returns
            FetchResult.Success(document = fixtureDocument("pirschheide/pirschheide-events.html", LISTING), etag = null, lastModified = null)
    }

    private companion object {
        const val LISTING = "https://www.pirschheide.com/pages/events"
        const val FEED = "https://www.pirschheide.com/products.json?limit=250"
    }
}
