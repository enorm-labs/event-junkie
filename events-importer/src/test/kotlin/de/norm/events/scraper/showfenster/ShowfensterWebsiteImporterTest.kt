package de.norm.events.scraper.showfenster

import de.norm.events.common.BERLIN
import de.norm.events.scraper.ApiClient
import de.norm.events.scraper.FetchResult
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.HttpFetchException
import de.norm.events.scraper.ImportResult
import de.norm.events.scraper.fixtureText
import de.norm.events.scraper.isForChildren
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.collections.shouldNotBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime

class ShowfensterWebsiteImporterTest {
    private val htmlFetcher: HtmlFetcher = mockk()
    private val sourceUrl = "https://www.showfenster-show.de/%C3%BCbersichtskalender"
    private val apiClient: ApiClient = mockk()
    private val importer = ShowfensterWebsiteImporter(htmlFetcher, apiClient, Clock.fixed(Instant.parse("2026-10-15T10:00:00Z"), BERLIN))

    private fun serve(html: String) {
        coEvery { htmlFetcher.fetch(sourceUrl, any(), any()) } returns
            FetchResult.Success(document = Jsoup.parse(html, sourceUrl), etag = "\"e1\"", lastModified = null)
        coEvery { htmlFetcher.fetchDocument(any()) } answers { Jsoup.parse(NO_PLAYERS_PAGE, firstArg<String>()) }
        coEvery { apiClient.fetchJson(any(), any()) } returns monthOf()
    }

    /** The calendar endpoint's answer for the month that starts at [referenceDate]. */
    private fun serveMonth(
        referenceDate: String,
        body: String
    ) {
        coEvery { apiClient.fetchJson(match { "referenceDate=$referenceDate&" in it }, any()) } returns body
    }

    private fun monthOf(vararg events: String) = """{"events": [${events.joinToString()}], "dates": {}}"""

    private fun night(
        id: String,
        start: String
    ) = """{"id": "$id", "slug": "$id", "title": "Kneipenquiz", "scheduling": {"config": {"startDate": "$start", "timeZoneId": "Europe/Berlin"}}}"""

    private suspend fun import(): ImportResult.Success = importer.importEvents(sourceUrl).shouldBeInstanceOf<ImportResult.Success>()

    @Test
    fun `imports the fixture and passes the validator on`() =
        runTest {
            serve(fixtureText("showfenster/showfenster-overview.html"))

            val result = importer.importEvents(sourceUrl)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events shouldHaveSize 56
            result.events.filterNot { it.isForChildren } shouldHaveSize 49
            result.etag shouldBe "\"e1\""
            result.complete shouldBe true
        }

    @Test
    fun `imports the nights of a later month, asked for with the page's visitor token`() =
        runTest {
            serve(fixtureText("showfenster/showfenster-overview.html"))
            serveMonth(NOVEMBER, fixtureText("showfenster/showfenster-calendar-2027-02.json"))

            val result = import()

            result.complete shouldBe true
            result.events shouldHaveSize 56 + 3
            val night = result.events.single { it.eventDate == LocalDate.of(2027, 2, 19) }
            night.title shouldBe "Nils Heinrich - Brückentage in Übergangsjacke"
            night.eventType shouldBe "COMEDY"
            night.startTime shouldBe LocalTime.of(19, 30)
            coVerify(exactly = 0) { apiClient.fetchJson(any(), isNull()) }
        }

    @Test
    fun `stores an overlapping night once, walks over one quiet month and stops after two`() =
        runTest {
            serve(fixtureText("showfenster/showfenster-overview.html"))
            serveMonth(NOVEMBER, monthOf(night("nov", "2026-11-28T18:30:00.000Z")))
            serveMonth(DECEMBER, monthOf(night("nov", "2026-11-28T18:30:00.000Z")))
            serveMonth(JANUARY, monthOf(night("jan", "2027-01-28T18:30:00.000Z")))

            val result = import()

            result.complete shouldBe true
            result.events.map { it.sourceId }.filter { it.endsWith(":nov") || it.endsWith(":jan") } shouldHaveSize 2
            // November to March: the night in January resets the count, February and March end it.
            coVerify(exactly = 5) { apiClient.fetchJson(any(), any()) }
        }

    @Test
    fun `a month that fails keeps the nights already read and leaves the run incomplete`() =
        runTest {
            serve(fixtureText("showfenster/showfenster-overview.html"))
            serveMonth(NOVEMBER, monthOf(night("nov", "2026-11-28T18:30:00.000Z")))
            coEvery { apiClient.fetchJson(match { DECEMBER in it }, any()) } throws HttpFetchException(403, sourceUrl)

            val result = import()

            result.complete shouldBe false
            result.events shouldHaveSize 56 + 1
            coVerify(exactly = 2) { apiClient.fetchJson(any(), any()) }
        }

    @Test
    fun `an answer that is not the month asked for leaves the run incomplete`() =
        runTest {
            listOf("<html></html>", "{}", monthOf(night("sep", "2026-09-12T18:30:00.000Z"))).forEach { answer ->
                serve(fixtureText("showfenster/showfenster-overview.html"))
                serveMonth(NOVEMBER, answer)

                val result = import()

                result.complete shouldBe false
                result.events shouldHaveSize 56
            }
        }

    @Test
    fun `a programme that never goes quiet stops at the cap and leaves the run incomplete`() =
        runTest {
            serve(fixtureText("showfenster/showfenster-overview.html"))
            var asked = 0
            coEvery { apiClient.fetchJson(any(), any()) } answers { monthOf(night("n${asked++}", "2028-06-01T18:30:00.000Z")) }

            import().complete shouldBe false

            asked shouldBe 12
        }

    @Test
    fun `a calendar page without the visitor token keeps its own month and leaves the run incomplete`() =
        runTest {
            serve(
                """<html><body><script type="application/json" id="wix-warmup-data">{"appsWarmupData": {"140603ad-af8d-84a5-2c80-a0f60cb47351": """ +
                    """{"widget": {"events": ${monthOf(night("oct", "2026-10-20T18:30:00.000Z"))}}}}}</script></body></html>"""
            )

            val result = import()

            result.complete shouldBe false
            result.events shouldHaveSize 1
            coVerify(exactly = 0) { apiClient.fetchJson(any(), any()) }
        }

    @Test
    fun `a 304 on the calendar page is NotModified`() =
        runTest {
            coEvery { htmlFetcher.fetch(sourceUrl, any(), any()) } returns FetchResult.NotModified

            importer.importEvents(sourceUrl, etag = "\"e1\"") shouldBe ImportResult.NotModified
        }

    @Test
    fun `reads the pages of upcoming concerts only`() =
        runTest {
            val overview = fixtureText("showfenster/showfenster-overview.html")
            serve(overview)
            val listed = ShowfensterOverviewPageScraper().scrape(Jsoup.parse(overview, sourceUrl), sourceUrl)
            val (upcoming, other) = listed.partition { it.eventType == "CONCERT" && !it.eventDate.isBefore(LocalDate.of(2026, 10, 15)) }

            importer.importEvents(sourceUrl)

            upcoming.shouldNotBeEmpty()
            other.filter { it.eventType == "CONCERT" }.shouldNotBeEmpty()
            upcoming.forEach { event -> coVerify(exactly = 1) { htmlFetcher.fetchDocument(event.sourceUrl) } }
            coVerify(exactly = upcoming.size) { htmlFetcher.fetchDocument(any()) }
        }

    @Test
    fun `bills the players a concert's page lists`() =
        runTest {
            serve(fixtureText("showfenster/showfenster-overview.html"))
            val nadiaLafi = "https://www.showfenster-show.de/event-details/nadia-lafi-konzert"
            coEvery { htmlFetcher.fetchDocument(nadiaLafi) } returns
                Jsoup.parse(fixtureText("showfenster/showfenster-event-a-life-in-colour.html"), nadiaLafi)

            val result = importer.importEvents(sourceUrl)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events
                .single { it.sourceUrl == nadiaLafi }
                .artists
                .map { it.name } shouldBe
                listOf("Jonathan Bratoëff", "Richard Maegraith", "Marcel Krömker")
        }

    @Test
    fun `a page without the Wix payload imports nothing`() =
        runTest {
            serve("<html><body><div id=\"calendar\"></div></body></html>")

            val result = importer.importEvents(sourceUrl)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events shouldHaveSize 0
        }

    private companion object {
        const val NOVEMBER = "2026-10-31T23:00:00Z"
        const val DECEMBER = "2026-11-30T23:00:00Z"
        const val JANUARY = "2026-12-31T23:00:00Z"
        const val NO_PLAYERS_PAGE =
            """<html><head><script type="application/json" id="wix-warmup-data">""" +
                """{"appsWarmupData":{"140603ad-af8d-84a5-2c80-a0f60cb47351":{"EventsPageInitialState":{"event":{"event":""" +
                """{"id":"e1","title":"Konzert","longDescription":{"nodes":[]}}}}}}}</script></head><body></body></html>"""
    }
}
