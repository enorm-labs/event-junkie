package de.norm.events.scraper.gretchen

import de.norm.events.scraper.FetchResult
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.HttpFetchException
import de.norm.events.scraper.ImportResult
import de.norm.events.scraper.fixtureDocument
import de.norm.events.scraper.fixtureText
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.jsoup.Jsoup
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

class GretchenWebsiteImporterTest {
    private lateinit var importer: GretchenWebsiteImporter
    private val htmlFetcher: HtmlFetcher = mockk()
    private val sourceUrl = "https://www.gretchen-club.de/"

    @BeforeEach
    fun setUp() {
        importer = GretchenWebsiteImporter(htmlFetcher)
        val document = fixtureDocument("gretchen/gretchen-overview.html", sourceUrl)

        coEvery { htmlFetcher.fetch(sourceUrl, any(), any()) } returns
            FetchResult.Success(
                document = document,
                etag = "\"abc123\"",
                lastModified = "Fri, 10 Jul 2026 03:00:00 GMT"
            )
        // A popup that names no shop, unless a test says otherwise.
        coEvery { htmlFetcher.postForm(POPUP_URL, any()) } returns ""
        coEvery { htmlFetcher.fetchDocument(any()) } answers { Jsoup.parse("<div class='gig_main'><h2>Night</h2><p></p></div>", firstArg<String>()) }
    }

    @Test
    fun `takes the text of the night's own page, without its credit lines`() =
        runTest {
            val page =
                "<div class='gig_main'><h2>TILAR</h2><span class='lineup'><p>Tilar (D) *live*</p></span>" +
                    "<p><strong>Glitzerndes Funk-Pop-Jazz Paralleluniversum.</strong><br><br>TILAR ist eine Band.<br><br>Photo: Florian Nielsen</p></div>"
            coEvery { htmlFetcher.fetchDocument(match { "id=3497" in it }) } answers { Jsoup.parse(page, firstArg<String>()) }

            val events = (importer.importEvents(sourceUrl) as ImportResult.Success).events

            events.single { it.sourceId == "gretchen:3497" }.description shouldBe "Glitzerndes Funk-Pop-Jazz Paralleluniversum.\n\nTILAR ist eine Band."
            events.first { it.sourceId != "gretchen:3497" }.description.shouldBeNull()
        }

    @Test
    fun `a page without its gig block flags the night, so the stored text stays`() =
        runTest {
            coEvery { htmlFetcher.fetchDocument(any()) } answers { Jsoup.parse("<p>Wartung</p>", firstArg<String>()) }

            (importer.importEvents(sourceUrl) as ImportResult.Success).events.all { it.detailUnavailable } shouldBe true
        }

    @Test
    fun `takes the ticket shop the TICKETS popup names`() =
        runTest {
            // The popup of 15 Years GRETCHEN: NATALIA DOCO on 2026-09-30: tixforgigs first, Resident Advisor second.
            val popup = fixtureText("gretchen/gretchen-ticket-popup.html")
            coEvery { htmlFetcher.postForm(POPUP_URL, match { it["list_id"] == "3497" }) } returns popup

            val result = importer.importEvents(sourceUrl) as ImportResult.Success
            result.events.single { it.sourceId == "gretchen:3497" }.ticketUrl shouldBe "https://www.tixforgigs.com/Event/73963"
        }

    @Test
    fun `keeps the card's Resident Advisor link when the popup fails`() =
        runTest {
            val withoutPopup = (importer.importEvents(sourceUrl) as ImportResult.Success).events.associateBy { it.sourceId }
            coEvery { htmlFetcher.postForm(POPUP_URL, any()) } throws HttpFetchException(statusCode = 500, url = POPUP_URL)

            val failed = (importer.importEvents(sourceUrl) as ImportResult.Success).events
            failed.forEach { it.ticketUrl shouldBe withoutPopup.getValue(it.sourceId).ticketUrl }
            failed.count { it.ticketUrl != null } shouldBe withoutPopup.values.count { it.ticketUrl != null }
        }

    @Test
    fun `importEvents extracts all events from fixture`() =
        runTest {
            val result = importer.importEvents(sourceUrl)
            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events shouldHaveSize 92
        }

    @Test
    fun `importEvents propagates conditional response headers`() =
        runTest {
            val result = importer.importEvents(sourceUrl)
            result.shouldBeInstanceOf<ImportResult.Success>()
            result.etag shouldBe "\"abc123\""
            result.lastModified shouldBe "Fri, 10 Jul 2026 03:00:00 GMT"
        }

    private companion object {
        const val POPUP_URL = "https://www.gretchen-club.de/funk/get_popup_vvk.php"
    }
}
