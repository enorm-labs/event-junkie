package de.norm.events.scraper.pastiche

import de.norm.events.scraper.FetchResult
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.HttpFetchException
import de.norm.events.scraper.ImportResult
import de.norm.events.scraper.ScrapedField
import de.norm.events.scraper.fixtureDocument
import de.norm.events.scraper.stubFetcher
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldStartWith
import io.kotest.matchers.types.shouldBeInstanceOf
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.time.LocalTime

class PasticheWebsiteImporterTest {
    private val htmlFetcher: HtmlFetcher = mockk()
    private val importer = PasticheWebsiteImporter(htmlFetcher)
    private val homepage = "https://pasticheinternational.com/"
    private val url = "https://pasticheinternational.com/programme-december"
    private val deadUrl = "https://pasticheinternational.com/programme-1"
    private val ramziUrl = "https://pasticheinternational.com/ramzi-i-live-i-22-10"

    @Test
    fun `reads each event's page and flags the ones that fail`() =
        runTest {
            coEvery { htmlFetcher.fetch(url, any(), any(), any()) } returns
                FetchResult.Success(document = fixtureDocument("pastiche/pastiche-programme.html", url), etag = "\"v1\"", lastModified = null)
            coEvery { htmlFetcher.fetchDocument(any()) } throws HttpFetchException(503, "https://pasticheinternational.com/")
            stubHomepage()
            stubFetcher(ramziUrl to "pastiche/pastiche-ramzi.html", fetcher = htmlFetcher)

            val result = importer.importEvents(homepage)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.etag shouldBe "\"v1\""
            result.events.map { it.detailUnavailable } shouldBe listOf(false, true)
            result.events
                .first()
                .imageUrl
                .orEmpty() shouldStartWith "https://freight.cargo.site/"
            coVerify(exactly = 0) { htmlFetcher.fetchDocument(url) }
        }

    @Test
    fun `stores the event page's start over the programme's, and keeps a stored start when the page fails`() =
        runTest {
            val page =
                """<div class="pages"><bodycopy><h1>Thurs, 22nd October<br />20:00 - 22:30</h1>""" +
                    """<column-set><column-unit slot="1">Text.</column-unit></column-set></bodycopy></div>"""
            stubFetcher(url to "pastiche/pastiche-programme.html", fetcher = htmlFetcher)
            coEvery { htmlFetcher.fetchDocument(any()) } throws HttpFetchException(503, "https://pasticheinternational.com/")
            stubHomepage()
            coEvery { htmlFetcher.fetchDocument(ramziUrl) } returns Jsoup.parse(page, ramziUrl)

            val result = importer.importEvents(homepage)

            result.shouldBeInstanceOf<ImportResult.Success>()
            val (read, failed) = result.events
            read.startTime shouldBe LocalTime.of(20, 0)
            read.endTime shouldBe LocalTime.of(22, 30)
            failed.detailUnavailable shouldBe true
            failed.detailPageOwns shouldContain ScrapedField.START_TIME
        }

    @Test
    fun `does not read the month's programme page again for a row without a button`() =
        runTest {
            stubHomepage()
            val html =
                """<div class="pages"><column-set><column-unit slot="0">Sat, 24th Oct</column-unit>""" +
                    """<column-unit slot="1"><b>Someone</b></column-unit><column-unit slot="2">Text</column-unit></column-set></div>"""
            coEvery { htmlFetcher.fetch(url, any(), any(), any()) } returns FetchResult.Success(Jsoup.parse(html, url), null, null)

            val result = importer.importEvents(homepage)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events.single().sourceUrl shouldBe url
            coVerify(exactly = 0) { htmlFetcher.fetchDocument(url) }
        }

    @Test
    fun `handles an empty page`() =
        runTest {
            stubHomepage()
            coEvery { htmlFetcher.fetch(url, any(), any(), any()) } returns FetchResult.Success(Jsoup.parse("<html></html>", url), null, null)

            val result = importer.importEvents(homepage)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events.shouldBeEmpty()
        }

    @Test
    fun `follows the homepage's first programme link that answers, past a dead one`() =
        runTest {
            stubHomepage()
            coEvery { htmlFetcher.fetch(url, any(), any(), any()) } returns FetchResult.Success(Jsoup.parse("<html></html>", url), "\"v2\"", null)

            val result = importer.importEvents(homepage)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.etag shouldBe "\"v2\""
            coVerify(exactly = 1) { htmlFetcher.fetch(deadUrl, any(), any(), any()) }
            coVerify(exactly = 1) { htmlFetcher.fetch(url, any(), any(), any()) }
            coVerify(exactly = 0) { htmlFetcher.fetch("https://pasticheinternational.com/programme-dez", any(), any(), any()) }
        }

    // The homepage of 2026-12-28 links its programme only in place, as `#programme-january`.
    @Test
    fun `follows a programme link the homepage makes in place`() =
        runTest {
            val january = "https://pasticheinternational.com/programme-january"
            coEvery { htmlFetcher.fetchDocument(homepage) } returns fixtureDocument("pastiche/pastiche-homepage-2026-12-28.html", homepage)
            coEvery { htmlFetcher.fetch(january, any(), any(), any()) } returns FetchResult.Success(Jsoup.parse("<html></html>", january), "\"v3\"", null)

            importer.importEvents(homepage).shouldBeInstanceOf<ImportResult.Success>()

            coVerify(exactly = 1) { htmlFetcher.fetch(january, any(), any(), any()) }
        }

    @Test
    fun `fails naming the homepage when it links no programme page`() =
        runTest {
            coEvery { htmlFetcher.fetchDocument(homepage) } returns
                Jsoup.parse("""<a href="/about">About</a><a href="https://elsewhere.example/programme">Other</a>""", homepage)

            val failure = shouldThrow<IllegalStateException> { importer.importEvents(homepage) }

            failure.message shouldBe "No programme link on the Pastiche homepage $homepage"
            coVerify(exactly = 0) { htmlFetcher.fetch(any(), any(), any(), any()) }
        }

    @Test
    fun `fails naming the homepage when every programme link is dead`() =
        runTest {
            coEvery { htmlFetcher.fetchDocument(homepage) } returns Jsoup.parse("""<a href="/programme-1">Programme</a>""", homepage)
            coEvery { htmlFetcher.fetch(deadUrl, any(), any(), any()) } throws HttpFetchException(404, deadUrl)

            val failure = shouldThrow<IllegalStateException> { importer.importEvents(homepage) }

            failure.message shouldBe "No programme link on the Pastiche homepage $homepage answers: $deadUrl"
        }

    @Test
    fun `a programme page that fails otherwise than dead fails the run`() =
        runTest {
            stubHomepage()
            coEvery { htmlFetcher.fetch(url, any(), any(), any()) } throws HttpFetchException(503, url)

            shouldThrow<HttpFetchException> { importer.importEvents(homepage) }.statusCode shouldBe 503
            coVerify(exactly = 0) { htmlFetcher.fetch("https://pasticheinternational.com/programme-dez", any(), any(), any()) }
        }

    private fun stubHomepage() {
        coEvery { htmlFetcher.fetchDocument(homepage) } returns fixtureDocument("pastiche/pastiche-homepage.html", homepage)
        coEvery { htmlFetcher.fetch(deadUrl, any(), any(), any()) } throws HttpFetchException(404, deadUrl)
    }
}
