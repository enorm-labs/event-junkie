package de.norm.events.scraper.sisyphos

import de.norm.events.common.BERLIN
import de.norm.events.scraper.ApiClient
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.HttpFetchException
import de.norm.events.scraper.ImportResult
import de.norm.events.scraper.fixtureText
import de.norm.events.scraper.stubFetcher
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.collections.shouldNotBeEmpty
import io.kotest.matchers.nulls.shouldBeNull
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
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

class SisyphosWebsiteImporterTest {
    private lateinit var importer: SisyphosWebsiteImporter
    private val apiClient: ApiClient = mockk()
    private val htmlFetcher: HtmlFetcher = mockk()
    private val feedUrl = "https://www.sisyphos-berlin.net/collections/tickets/products.json"
    private val calendarUrl = "https://dashboard.sisyphos-berlin.net/kalender-media/events.json"

    /** A Wednesday, outside the sisy.fan window, with the calendar's NICHTGEBURTSTAG two days ahead. */
    private val wednesday = LocalDateTime.of(2026, 9, 30, 12, 0)

    /** The Saturday of the sisy.fan fixture's weekend, inside the window. */
    private val saturday = LocalDateTime.of(2026, 9, 26, 12, 0)

    private fun importerAt(time: LocalDateTime): SisyphosWebsiteImporter =
        SisyphosWebsiteImporter(apiClient, htmlFetcher, Clock.fixed(time.atZone(BERLIN).toInstant(), BERLIN))

    /** A calendar feed with one night per opening and closing, as UTC instants. */
    private fun calendar(vararg nights: Pair<String, String>): String =
        nights.joinToString(",", "[", "]") { (opens, closes) -> """{"title": "NIGHT", "startRaw": "$opens", "endRaw": "$closes"}""" }

    private suspend fun SisyphosWebsiteImporter.run(): ImportResult.Success {
        val result = importEvents(feedUrl)
        result.shouldBeInstanceOf<ImportResult.Success>()
        return result
    }

    @BeforeEach
    fun setUp() {
        importer = importerAt(wednesday)
        coEvery { apiClient.fetchJson(calendarUrl) } returns fixtureText("sisyphos/sisyphos-calendar.json")
        coEvery { apiClient.fetchJson(feedUrl) } returns fixtureText("sisyphos/sisyphos-tickets.json")
        // The weekend's own page stands in for the home page: both carry the same timetable.
        stubFetcher("https://sisy.fan/" to "sisyphos/sisyfan-weekend.html", fetcher = htmlFetcher)
    }

    @Test
    fun `the calendar's later nights are imported with the shop's price joined in`() =
        runTest {
            val result = importer.run()
            result.events.map { it.sourceId } shouldBe
                listOf("sisyphos:2026-10-02", "sisyphos:2026-10-10", "sisyphos:2026-10-23", "sisyphos:2026-11-14", "sisyphos:2026-11-27", "sisyphos:2027-01-01")
            val generations = result.events.single { it.sourceId == "sisyphos:2026-10-10" }
            generations.startTime shouldBe LocalTime.of(14, 0)
            generations.pricePresale shouldBe BigDecimal("25.00")
            generations.ticketUrl shouldBe "https://www.sisyphos-berlin.net/products/generations-10-okt-2026"
            result.complete shouldBe true
            coVerify(exactly = 1) { apiClient.fetchJson(calendarUrl) }
            coVerify(exactly = 1) { apiClient.fetchJson(feedUrl) }
        }

    @Test
    fun `NICHTGEBURTSTAG opens on Friday at 22 00 and closes on Tuesday at 10 00`() =
        runTest {
            val weekend = importer.run().events.single { it.title == "SISY 54 - NICHTGEBURTSTAG" }
            weekend.eventDate shouldBe LocalDate.of(2026, 10, 2)
            weekend.startTime shouldBe LocalTime.of(22, 0)
            weekend.endDate shouldBe LocalDate.of(2026, 10, 6)
            weekend.endTime shouldBe LocalTime.of(10, 0)
        }

    @Test
    fun `importEvents reports no conditional-cache headers`() =
        runTest {
            val result = importer.importEvents(feedUrl, etag = "W/\"stale\"", lastModified = "yesterday")
            result.shouldBeInstanceOf<ImportResult.Success>()
            result.etag.shouldBeNull()
            result.lastModified.shouldBeNull()
        }

    @Test
    fun `an empty shop collection leaves the calendar nights without a price`() =
        runTest {
            coEvery { apiClient.fetchJson(feedUrl) } returns """{"products": []}"""
            val result = importer.run()
            result.events shouldHaveSize 6
            result.events.mapNotNull { it.pricePresale }.shouldBeEmpty()
        }

    @Test
    fun `outside the window sisy fan is not read`() =
        runTest {
            importer.run()
            coVerify(exactly = 0) { htmlFetcher.fetchDocument(any()) }
        }

    @Test
    fun `outside the window a night dated today or earlier is left out`() =
        runTest {
            importerAt(LocalDateTime.of(2026, 10, 11, 5, 0)).run().events.map { it.eventDate.toString() } shouldBe
                listOf("2026-10-23", "2026-11-14", "2026-11-27", "2027-01-01")
        }

    @Test
    fun `inside the window the weekend's calendar night takes the sisy fan line-up`() =
        runTest {
            val result = importerAt(saturday).run()
            result.events.map { it.sourceId } shouldBe
                listOf(
                    "sisyphos:2026-09-25",
                    "sisyphos:2026-10-02",
                    "sisyphos:2026-10-10",
                    "sisyphos:2026-10-23",
                    "sisyphos:2026-11-14",
                    "sisyphos:2026-11-27",
                    "sisyphos:2027-01-01"
                )
            val weekend = result.events.single { it.sourceId == "sisyphos:2026-09-25" }
            weekend.title shouldBe "HAPPY RAVE HAPPY LIFE"
            weekend.startTime shouldBe LocalTime.of(22, 0)
            weekend.artists.shouldNotBeEmpty()
            weekend.lineupSourceUrl shouldBe "https://sisy.fan/events/from/25.09.2026/to/28.09.2026"
            result.unparsedPages shouldBe 0
            coVerify(exactly = 1) { htmlFetcher.fetchDocument("https://sisy.fan/") }
        }

    @Test
    fun `inside the window a night that ended yesterday is left out, and today's night takes the line-up`() =
        runTest {
            coEvery { apiClient.fetchJson(calendarUrl) } returns
                calendar(
                    "2026-09-24T12:00:00.000Z" to "2026-09-24T20:00:00.000Z",
                    "2026-09-25T20:00:00.000Z" to "2026-09-28T08:00:00.000Z",
                    "2026-09-26T12:00:00.000Z" to "2026-09-26T21:00:00.000Z"
                )
            coEvery { apiClient.fetchJson(feedUrl) } returns """{"products": []}"""
            val result = importerAt(LocalDateTime.of(2026, 9, 25, 23, 0)).run()
            result.events.map { it.sourceId } shouldBe listOf("sisyphos:2026-09-25", "sisyphos:2026-09-26")
            val (today, tomorrow) = result.events
            today.artists.shouldNotBeEmpty()
            tomorrow.artists.shouldBeEmpty()
        }

    @Test
    fun `inside the window yesterday's night that runs past midnight into today is kept`() =
        runTest {
            coEvery { apiClient.fetchJson(calendarUrl) } returns
                calendar(
                    "2026-09-23T12:00:00.000Z" to "2026-09-23T20:00:00.000Z",
                    "2026-09-24T21:00:00.000Z" to "2026-09-25T04:00:00.000Z",
                    "2026-09-25T20:00:00.000Z" to "2026-09-28T08:00:00.000Z"
                )
            coEvery { apiClient.fetchJson(feedUrl) } returns """{"products": []}"""
            val result = importerAt(LocalDateTime.of(2026, 9, 25, 23, 0)).run()
            result.events.map { it.sourceId } shouldBe listOf("sisyphos:2026-09-24", "sisyphos:2026-09-25")
            val (yesterday, today) = result.events
            yesterday.artists.shouldBeEmpty()
            today.artists.shouldNotBeEmpty()
        }

    @Test
    fun `early on Sunday the Friday weekend still runs and keeps the line-up`() =
        runTest {
            val result = importerAt(LocalDateTime.of(2026, 9, 27, 2, 0)).run()
            result.events shouldHaveSize 7
            val weekend = result.events.single { it.sourceId == "sisyphos:2026-09-25" }
            weekend.artists.shouldNotBeEmpty()
        }

    @Test
    fun `a failed sisy fan fetch leaves out the nights dated today or earlier`() =
        runTest {
            coEvery { htmlFetcher.fetchDocument(any()) } throws HttpFetchException(503, "https://sisy.fan/")
            val result = importerAt(LocalDateTime.of(2026, 10, 10, 12, 0)).run()
            result.events.map { it.eventDate.toString() } shouldBe listOf("2026-10-23", "2026-11-14", "2026-11-27", "2027-01-01")
            result.complete shouldBe true
            result.unparsedPages shouldBe 0
        }

    @Test
    fun `a sisy fan page with no timetable leaves out today's nights and reports an unparsed page`() =
        runTest {
            coEvery { htmlFetcher.fetchDocument("https://sisy.fan/") } returns Jsoup.parse("<main><h2>Maintenance</h2></main>", "https://sisy.fan/")
            val result = importerAt(LocalDateTime.of(2026, 10, 10, 12, 0)).run()
            result.events.map { it.eventDate.toString() } shouldBe listOf("2026-10-23", "2026-11-14", "2026-11-27", "2027-01-01")
            result.complete shouldBe true
            result.unparsedPages shouldBe 1
        }

    @Test
    fun `a sisy fan timetable with no sets yet is no unparsed page`() =
        runTest {
            coEvery { htmlFetcher.fetchDocument("https://sisy.fan/") } returns
                Jsoup.parse(
                    """<div class="timetable"><h1>NEXT <span class="event-dates">09.10.2026 – 12.10.2026</span></h1></div>""",
                    "https://sisy.fan/"
                )
            importerAt(LocalDateTime.of(2026, 10, 10, 12, 0)).run().unparsedPages shouldBe 0
        }

    @Test
    fun `a calendar failure imports the shop and the weekends as an incomplete run`() =
        runTest {
            coEvery { apiClient.fetchJson(calendarUrl) } throws HttpFetchException(503, calendarUrl)
            val result = importerAt(saturday).run()
            result.events.map { it.sourceId } shouldBe listOf("sisyphos:2026-10-10", "sisyphos:2026-09-25")
            result.complete shouldBe false
        }

    @Test
    fun `outside the window a calendar failure imports the shop's later nights as an incomplete run`() =
        runTest {
            coEvery { apiClient.fetchJson(calendarUrl) } throws HttpFetchException(503, calendarUrl)
            val result = importer.run()
            result.events.map { it.sourceId } shouldBe listOf("sisyphos:2026-10-10")
            result.complete shouldBe false
        }

    @Test
    fun `a shop failure imports the calendar without prices as a complete run, each night keeping its stored price`() =
        runTest {
            coEvery { apiClient.fetchJson(feedUrl) } throws HttpFetchException(429, feedUrl)
            val result = importer.run()
            result.events shouldHaveSize 6
            result.events.mapNotNull { it.pricePresale }.shouldBeEmpty()
            result.events.all { it.detailUnavailable } shouldBe true
            result.complete shouldBe true
        }

    @Test
    fun `a good shop read keeps no stored price, so a price the shop removed clears`() =
        runTest {
            importer.run().events.none { it.detailUnavailable } shouldBe true
        }

    @Test
    fun `a shop failure joins the shop nights of the last run`() =
        runTest {
            importer.run()
            coEvery { apiClient.fetchJson(feedUrl) } throws HttpFetchException(429, feedUrl)
            val generations = importer.run().events.single { it.sourceId == "sisyphos:2026-10-10" }
            generations.pricePresale shouldBe BigDecimal("25.00")
        }

    @Test
    fun `outside the window a calendar and shop failure fails the run with the shop's error`() =
        runTest {
            coEvery { apiClient.fetchJson(calendarUrl) } throws HttpFetchException(503, calendarUrl)
            coEvery { apiClient.fetchJson(feedUrl) } throws HttpFetchException(429, feedUrl)
            shouldThrow<HttpFetchException> { importer.importEvents(feedUrl) }.statusCode shouldBe 429
        }

    @Test
    fun `a run where all three sites fail fails with the shop's error`() =
        runTest {
            coEvery { apiClient.fetchJson(calendarUrl) } throws HttpFetchException(503, calendarUrl)
            coEvery { apiClient.fetchJson(feedUrl) } throws HttpFetchException(429, feedUrl)
            coEvery { htmlFetcher.fetchDocument(any()) } throws HttpFetchException(503, "https://sisy.fan/")
            shouldThrow<HttpFetchException> { importerAt(saturday).importEvents(feedUrl) }.statusCode shouldBe 429
        }
}
