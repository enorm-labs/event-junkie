package de.norm.events.scraper.monarch

import de.norm.events.scraper.FetchResult
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.ImportResult
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldStartWith
import io.kotest.matchers.types.shouldBeInstanceOf
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.jsoup.Jsoup
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.LocalTime

class MonarchWebsiteImporterTest {
    private lateinit var importer: MonarchWebsiteImporter
    private val htmlFetcher: HtmlFetcher = mockk()
    private val sourceUrl = "https://kottimonarch.de/programm.php"

    @BeforeEach
    fun setUp() {
        importer = MonarchWebsiteImporter(htmlFetcher)
        coEvery { htmlFetcher.fetch(sourceUrl, any(), any()) } returns
            FetchResult.Success(
                document = fixtureDocument("monarch/monarch-overview.html", sourceUrl),
                etag = "\"monarch-etag\"",
                lastModified = "Sun, 12 Jul 2026 08:00:00 GMT"
            )
    }

    @Test
    fun `importEvents parses the programme and propagates conditional headers`() =
        runTest {
            val result = importer.importEvents(sourceUrl)
            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events shouldHaveSize 18
            result.events.first().title shouldBe "SAINT PERRY PEAN"
            result.etag shouldBe "\"monarch-etag\""
            result.lastModified shouldBe "Sun, 12 Jul 2026 08:00:00 GMT"
        }

    @Test
    fun `importEvents returns an empty list for a page without events`() =
        runTest {
            val emptyDoc = Jsoup.parse("<html><body><p>No events</p></body></html>", sourceUrl)
            coEvery { htmlFetcher.fetch(sourceUrl, any(), any()) } returns
                FetchResult.Success(document = emptyDoc, etag = null, lastModified = null)

            val result = importer.importEvents(sourceUrl)
            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events shouldHaveSize 0
        }

    @Test
    fun `a night whose ticket link is a ditix page reads it, a night with another shop is not fetched`() =
        runTest {
            val listing =
                """
                <html><body>
                  <div style='border-bottom:1px solid #cccccc;'><b>Samstag 16/01/2027-23:00</b><br>
                    <a href=$CHEERS_QUEERS target=_blank>Ticket Vorverkauf</a><br>
                    <table><tr><td id=td1><b><div>CHEERS QUEERS</div></b></td></tr></table>
                  </div>
                  <div style='border-bottom:1px solid #cccccc;'><b>Freitag 15/01/2027-20:00</b><br>
                    <a href=$EVENTIM target=_blank>Ticket Vorverkauf</a><br>
                    <table><tr><td id=td1><b><div>SOME BAND (KONZERT)</div></b></td></tr></table>
                  </div>
                </body></html>
                """.trimIndent()
            coEvery { htmlFetcher.fetch(sourceUrl, any(), any()) } returns
                FetchResult.Success(document = Jsoup.parse(listing, sourceUrl), etag = null, lastModified = null)
            coEvery { htmlFetcher.fetchDocument(CHEERS_QUEERS) } returns fixtureDocument("ditix/ditix-cheers-queers.html", CHEERS_QUEERS)

            val result = importer.importEvents(sourceUrl)

            result.shouldBeInstanceOf<ImportResult.Success>()
            val party = result.events.single { it.title == "CHEERS QUEERS" }
            party.sourceUrl shouldBe CHEERS_QUEERS
            party.startTime shouldBe LocalTime.of(23, 0)
            party.endDate shouldBe LocalDate.of(2027, 1, 17)
            party.endTime shouldBe LocalTime.of(5, 0)
            party.pricePresale shouldBe "11".toBigDecimal()
            party.priceBoxOffice shouldBe "17".toBigDecimal()
            party.description.shouldNotBeNull() shouldStartWith "🔥 NEW CHEERS QUEERS ERA!"
            party.promoters.shouldBeEmpty()

            val concert = result.events.single { it.title == "SOME BAND" }
            concert.sourceUrl shouldBe sourceUrl
            concert.description.shouldBeNull()
            coVerify(exactly = 0) { htmlFetcher.fetchDocument(EVENTIM) }
        }

    private companion object {
        const val CHEERS_QUEERS = "https://hausofus.ditix.shop/event/pouzdboyhf9qzfg1"
        const val EVENTIM = "https://www.eventim.de/event/some-band-123/"
    }
}
