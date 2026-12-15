package de.norm.events.scraper.peteredel

import de.norm.events.scraper.FetchResult
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.ImportResult
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.fixtureDocument
import de.norm.events.scraper.stubFetcher
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalTime

/**
 * Unit tests for [PeterEdelWebsiteImporter]: the card list merged with each event page. Two event pages are stubbed; the
 * rest answer an empty page, so those rows keep the card's data alone.
 */
class PeterEdelWebsiteImporterTest {
    private val htmlFetcher: HtmlFetcher = mockk()
    private val importer = PeterEdelWebsiteImporter(htmlFetcher)
    private val listingUrl = "https://www.peteredel.de/events/"
    private val flowerFaceUrl = "${listingUrl}flower-face-00004/"
    private val soldOutUrl = "${listingUrl}das-grosse-advents-rudelsingen-00001/"

    private suspend fun import(): List<ScrapedEvent> {
        coEvery { htmlFetcher.fetch(listingUrl, any(), any()) } returns
            FetchResult.Success(fixtureDocument("peteredel/peteredel-overview.html", listingUrl), etag = null, lastModified = null)
        stubFetcher(
            flowerFaceUrl to "peteredel/peteredel-detail-flower-face.html",
            soldOutUrl to "peteredel/peteredel-detail-sold-out.html",
            fetcher = htmlFetcher
        )
        coEvery { htmlFetcher.fetchDocument(match { it != flowerFaceUrl && it != soldOutUrl }) } returns Jsoup.parse("<html><body></body></html>", listingUrl)
        val result = importer.importEvents(listingUrl)
        result.shouldBeInstanceOf<ImportResult.Success>()
        return result.events
    }

    @Test
    fun `merges each card with its event page`() =
        runTest {
            val events = import()
            events shouldHaveSize 26
            val flowerFace = events.single { it.sourceUrl == flowerFaceUrl }
            flowerFace.title shouldBe "Flower Face"
            flowerFace.doorsTime shouldBe LocalTime.of(19, 0)
            flowerFace.startTime shouldBe LocalTime.of(20, 0)
            flowerFace.ticketUrl shouldBe "https://loft.de/event/20270413-flower-face/"
            flowerFace.pricePresale shouldBe BigDecimal("27.00")
            flowerFace.eventType shouldBe "CONCERT"
            flowerFace.promoters shouldContainExactly listOf("LOFT Concerts")

            val soldOut = events.single { it.sourceUrl == soldOutUrl }
            soldOut.soldOut shouldBe true
            soldOut.ticketUrl shouldBe "https://tickets.rudelsingen.de/event/das-advents-rudelsingen-2026-in-weiensee-h5vubs"
        }

    @Test
    fun `keeps the card's data where the event page fails`() =
        runTest {
            val afterWork = import().single { it.sourceUrl == "${listingUrl}after-work-videodome-00011/" }
            afterWork.startTime shouldBe LocalTime.of(18, 0)
            afterWork.doorsTime.shouldBeNull()
            afterWork.ticketUrl.shouldBeNull()
            afterWork.pricePresale shouldBe BigDecimal("11.34")
        }

    @Test
    fun `returns no events for a page without a programme`() =
        runTest {
            coEvery { htmlFetcher.fetch(listingUrl, any(), any()) } returns
                FetchResult.Success(Jsoup.parse("<html><body><main></main></body></html>", listingUrl), etag = null, lastModified = null)
            val result = importer.importEvents(listingUrl)
            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events.shouldBeEmpty()
        }
}
