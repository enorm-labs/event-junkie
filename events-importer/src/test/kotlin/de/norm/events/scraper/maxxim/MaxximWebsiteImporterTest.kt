package de.norm.events.scraper.maxxim

import de.norm.events.common.BERLIN
import de.norm.events.scraper.ApiClient
import de.norm.events.scraper.FetchResult
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.HttpFetchException
import de.norm.events.scraper.ImportResult
import de.norm.events.scraper.fixtureText
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.jsoup.Jsoup
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.LocalDate

class MaxximWebsiteImporterTest {
    private val htmlFetcher: HtmlFetcher = mockk()
    private val apiClient: ApiClient = mockk()
    private val sourceUrl = "https://www.maxxim-berlin.de/partys"
    private val importer = MaxximWebsiteImporter(htmlFetcher, apiClient, Clock.fixed(Instant.parse("2026-08-01T10:00:00Z"), BERLIN))

    @BeforeEach
    fun setUp() {
        // The saved page is trimmed to its events, so the widget state the month requests need is put back.
        val html = fixtureText("maxxim/maxxim-overview.html").replaceFirst("\"siteSettings\":", "$WIDGET_STATE\"siteSettings\":")
        coEvery { htmlFetcher.fetch(sourceUrl, any(), any()) } returns
            FetchResult.Success(document = Jsoup.parse(html, sourceUrl), etag = "W/\"c7f7\"", lastModified = null)
        coEvery { apiClient.fetchJson(any(), TOKEN) } returns """{"events": []}"""
    }

    @Test
    fun `imports the nights past the page's list, with their price, from the current month on`() =
        runTest {
            coEvery { apiClient.fetchJson(match { "referenceDate=$AUGUST&" in it }, TOKEN) } returns
                fixtureText("maxxim/maxxim-calendar-2027-02.json")

            val result = importer.importEvents(sourceUrl).shouldBeInstanceOf<ImportResult.Success>()

            result.complete shouldBe true
            result.events shouldHaveSize 18 + 2
            val night = result.events.single { it.eventDate == LocalDate.parse("2027-02-16") }
            night.title shouldBe "FAR OUT FOREVER YOUNG"
            night.sourceId shouldBe "maxxim:far-out-forever-young-1"
            night.pricePresale shouldBe BigDecimal("8.00")
            night.soldOut shouldBe false
        }

    @Test
    fun `a month that fails keeps the page's nights and leaves the run incomplete`() =
        runTest {
            coEvery { apiClient.fetchJson(any(), any()) } throws HttpFetchException(403, sourceUrl)

            val result = importer.importEvents(sourceUrl).shouldBeInstanceOf<ImportResult.Success>()

            result.complete shouldBe false
            result.events shouldHaveSize 18
        }

    @Test
    fun `a 304 on the page is NotModified and asks for no month`() =
        runTest {
            coEvery { htmlFetcher.fetch(sourceUrl, any(), any()) } returns FetchResult.NotModified

            importer.importEvents(sourceUrl, etag = "W/\"c7f7\"") shouldBe ImportResult.NotModified

            coVerify(exactly = 0) { apiClient.fetchJson(any(), any()) }
        }

    private companion object {
        const val TOKEN = "visitor-token"
        const val AUGUST = "2026-07-31T22:00:00Z"
        const val WIDGET_STATE = """"component": {"id": "comp-1"}, "instance": {"instance": "$TOKEN"}, """
    }
}
