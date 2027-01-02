package de.norm.events.scraper.mehringhof

import de.norm.events.event.ArtistRole
import de.norm.events.scraper.FetchResult
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.ImportResult
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.fixtureDocument
import de.norm.events.scraper.stubFetcher
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.jsoup.Jsoup
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

class MehringhofWebsiteImporterTest {
    private val htmlFetcher: HtmlFetcher = mockk()
    private val importer = MehringhofWebsiteImporter(htmlFetcher)
    private val sourceUrl = "https://www.mehringhoftheater.de/programm/"
    private val november = "https://www.mehringhoftheater.de/programm/november-2026/"
    private val december = "https://www.mehringhoftheater.de/programm/dezember-2026/"

    @BeforeEach
    fun setUp() {
        stubFetcher(
            sourceUrl to "mehringhof/mehringhof-programm.html",
            november to "mehringhof/mehringhof-programm-november.html",
            december to "mehringhof/mehringhof-programm-dezember.html",
            fetcher = htmlFetcher
        )
        coEvery { htmlFetcher.fetchDocument(match { "/produkte/" in it }) } answers { fixtureDocument("mehringhof/mehringhof-ticket.html", firstArg()) }
    }

    @Test
    fun `walks the three months and keeps the listing's title over the ticket page's`() =
        runTest {
            val result = importer.importEvents(sourceUrl)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.complete shouldBe true
            result.events.map { it.eventDate.monthValue }.distinct() shouldBe listOf(10, 11, 12)
            val show = result.events.first { it.sourceId == "mehringhof:94723" }
            show.title shouldBe "Hinnerk Köhn mit NOIR (Berlin Premiere)"
            show.description.shouldNotBeNull()
            show.soldOut shouldBe true
        }

    private suspend fun importRow(
        title: String,
        text: String
    ): ScrapedEvent {
        val programme =
            """<table><tr><td>12.02. 20 Uhr</td><td><a href="https://tickets.mehringhoftheater.de/produkte/1-tickets-am-12-02-2027">$title</a></td><td></td></tr></table>"""
        val ticket = """<script type="application/ld+json">{"@type":"Event","name":"$title","description":"$text"}</script>"""
        coEvery { htmlFetcher.fetch(sourceUrl, any(), any(), any()) } returns FetchResult.Success(Jsoup.parse(programme, sourceUrl), null, null)
        coEvery { htmlFetcher.fetchDocument(match { "/produkte/" in it }) } answers { Jsoup.parse(ticket, firstArg<String>()) }
        return importer
            .importEvents(sourceUrl)
            .shouldBeInstanceOf<ImportResult.Success>()
            .events
            .single()
    }

    @Test
    fun `adds the guest the ticket page names on a line of its own (event 22812)`() =
        runTest {
            val show = importRow("Kawus Kalantar & Ivan Thieme mit Eine Frage noch", "<p>GAST: KINAN AL</p><p>Kawus und Ivan sind da.</p>")

            show.artists.map { it.name to it.role } shouldBe
                listOf("Kawus Kalantar" to ArtistRole.HEADLINER, "Ivan Thieme" to ArtistRole.HEADLINER, "KINAN AL" to ArtistRole.GUEST)
        }

    @Test
    fun `bills the cast the ticket page lists under a title that names nobody (event 22815)`() =
        runTest {
            val show =
                importRow("Verprügelt mit Drachen - Podcast Aufzeichnung", "<p>Erlebe die Comedians Jonas Imam, Falk Pyrczek und Ivan Thieme live.</p>")

            show.artists.map { it.name } shouldBe listOf("Jonas Imam", "Falk Pyrczek", "Ivan Thieme")
        }
}
