package de.norm.events.scraper.so36

import de.norm.events.event.ArtistRole
import de.norm.events.event.EventType
import de.norm.events.scraper.FetchResult
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.ImportResult
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.fixtureDocument
import de.norm.events.scraper.isForChildren
import de.norm.events.scraper.stubFetcher
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.jsoup.Jsoup
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate

/**
 * Unit tests for [So36WebsiteImporter].
 *
 * Two detail pages (a concert and a party) are stubbed explicitly; every other discovered event
 * degrades to its overview data.
 */
class So36WebsiteImporterTest {
    private val htmlFetcher: HtmlFetcher = mockk()
    private lateinit var importer: So36WebsiteImporter
    private val sourceUrl = "https://www.so36.com/tickets"
    private val concertUrl =
        "https://www.so36.com/produkte/95201-tickets-poison-ruin-so36-berlin-am-09-07-2026"
    private val partyUrl =
        "https://www.so36.com/produkte/97683-tickets-last-night-so36-berlin-am-03-07-2026"

    @BeforeEach
    fun setUp() {
        importer = So36WebsiteImporter(htmlFetcher)

        coEvery { htmlFetcher.fetch(sourceUrl, any(), any()) } returns
            FetchResult.Success(
                document = fixtureDocument("so36/so36-overview.html", sourceUrl),
                etag = "\"so36-etag\"",
                lastModified = "Fri, 03 Jul 2026 21:00:00 GMT"
            )

        stubFetcher(
            concertUrl to "so36/so36-detail-concert.html",
            partyUrl to "so36/so36-detail-party.html",
            fetcher = htmlFetcher
        )

        // Every other detail page returns an empty document, so the importer
        // degrades to the overview data (title + date from the product link).
        coEvery {
            htmlFetcher.fetchDocument(match { it != concertUrl && it != partyUrl })
        } returns Jsoup.parse(EMPTY_DETAIL, sourceUrl)
    }

    private fun events(result: ImportResult): List<ScrapedEvent> {
        result.shouldBeInstanceOf<ImportResult.Success>()
        return result.events
    }

    @Test
    fun `imports all discovered events and propagates conditional headers`() =
        runTest {
            val result = importer.importEvents(sourceUrl)
            result.shouldBeInstanceOf<ImportResult.Success>()
            // 108 on the overview, the four `ROLLER KIDZ` children's discos among them (#3796).
            result.events shouldHaveSize 108
            result.events.count { it.isForChildren } shouldBe 4
            result.etag shouldBe "\"so36-etag\""
            result.lastModified shouldBe "Fri, 03 Jul 2026 21:00:00 GMT"
        }

    @Test
    fun `enriches a concert with detail-page data`() =
        runTest {
            val concert = events(importer.importEvents(sourceUrl)).first { it.sourceId == "so36:95201" }
            concert.eventType shouldBe EventType.CONCERT.name
            concert.pricePresale shouldBe BigDecimal("22.0")
            concert.ticketUrl shouldBe "https://www.greyzone-tickets.de/produkte/1271"
            concert.artists shouldHaveSize 3
            concert.description.shouldNotBeNull()
            concert.eventDate shouldBe LocalDate.of(2026, 7, 9)
        }

    @Test
    fun `enriches a party with detail-page data and no lineup`() =
        runTest {
            val party = events(importer.importEvents(sourceUrl)).first { it.sourceId == "so36:97683" }
            party.eventType shouldBe EventType.PARTY.name
            party.artists shouldHaveSize 0
            party.title shouldBe "LAST NIGHT"
        }

    @Test
    fun `degrades to overview data when a detail page is empty`() =
        runTest {
            // KOMA AMED's detail page is stubbed empty, so only the overview
            // title and date survive; the type stays unset (defaults later to OTHER).
            val komaAmed = events(importer.importEvents(sourceUrl)).first { it.sourceId == "so36:93680" }
            komaAmed.title shouldBe "KOMA AMED"
            komaAmed.eventDate shouldBe LocalDate.of(2026, 7, 4)
            komaAmed.eventType shouldBe null
        }

    @Test
    fun `keeps the detail page's label-opened support acts through the overview merge`() =
        runTest {
            val url = "https://www.so36.com/produkte/99596-tickets-poebel-gesocks-so36-berlin-am-03-10-2026"
            val overview =
                """<html><body><a href="$url" title="Tickets PÖBEL &amp; GESOCKS in Berlin am 03.10.2026">""" +
                    "Tickets PÖBEL &amp; GESOCKS in Berlin am 03.10.2026</a></body></html>"
            coEvery { htmlFetcher.fetch(sourceUrl, any(), any()) } returns
                FetchResult.Success(document = Jsoup.parse(overview, sourceUrl), etag = null, lastModified = null)
            stubFetcher(url to "so36/so36-detail-support-label.html", fetcher = htmlFetcher)

            val event = events(importer.importEvents(sourceUrl)).single()
            event.artists.filter { it.role == ArtistRole.SUPPORT }.map { it.name } shouldBe listOf("GRENZER", "BIERTOIFEL")
        }

    @Test
    fun `yields no event for a ticket the overview lists for another house`() =
        runTest {
            val gleis9 = "https://www.so36.com/produkte/98300-tickets-bloody-hawk-gleis9-bochum-am-29-11-2026"
            val overview =
                """<html><body>""" +
                    """<a href="$gleis9" title="Tickets BLOODY HAWK in Bochum am 29.11.2026">Tickets BLOODY HAWK in Bochum am 29.11.2026</a>""" +
                    """<a href="$concertUrl" title="Tickets POISON RUIN in Berlin am 09.07.2026">Tickets POISON RUIN in Berlin am 09.07.2026</a>""" +
                    "</body></html>"
            coEvery { htmlFetcher.fetch(sourceUrl, any(), any()) } returns
                FetchResult.Success(document = Jsoup.parse(overview, sourceUrl), etag = null, lastModified = null)
            stubFetcher(gleis9 to "so36/so36-detail-other-house.html", fetcher = htmlFetcher)

            events(importer.importEvents(sourceUrl)).map { it.sourceId } shouldBe listOf("so36:95201")
        }

    @Test
    fun `lists a festival once when the shop sells a festival and a weekend ticket`() =
        runTest {
            val result = importTitles("GROSSSTADTWAHNSINN 2027 - FESTIVALTICKET", "GROSSSTADTWAHNSINN 2027 - WEEKENDTICKET")

            result.map { it.sourceId to it.title } shouldBe listOf("so36:1" to "GROSSSTADTWAHNSINN 2027")
        }

    @Test
    fun `keeps a weekend ticket that has no festival ticket beside it`() =
        runTest {
            val result = importTitles("PUNK WEEKENDER - WEEKENDTICKET", "GROSSSTADTWAHNSINN 2027 - FESTIVALTICKET")

            result.map { it.title } shouldBe listOf("PUNK WEEKENDER - WEEKENDTICKET", "GROSSSTADTWAHNSINN 2027")
        }

    /** Imports an overview with one product per title, their detail pages empty. */
    private suspend fun importTitles(vararg titles: String): List<ScrapedEvent> {
        val links =
            titles.withIndex().joinToString("") { (index, title) ->
                val url = "https://www.so36.com/produkte/${index + 1}-tickets-x-so36-berlin-am-1${index + 1}-11-2027"
                """<a href="$url">Tickets $title in Berlin am 11.11.2027</a>"""
            }
        coEvery { htmlFetcher.fetch(sourceUrl, any(), any()) } returns
            FetchResult.Success(document = Jsoup.parse("<html><body>$links</body></html>", sourceUrl), etag = null, lastModified = null)
        return events(importer.importEvents(sourceUrl))
    }

    private companion object {
        private const val EMPTY_DETAIL = "<html><body><div>empty</div></body></html>"
    }
}
