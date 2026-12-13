package de.norm.events.scraper.bigfeeling

import de.norm.events.scraper.FetchResult
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.ImportResult
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.time.LocalTime

/** Unit tests for the three BigFeeling hall importers, with the saved list and event pages behind a mocked fetcher. */
class BigFeelingWebsiteImporterTest {
    private val htmlFetcher: HtmlFetcher = mockk()

    private fun listed() {
        coEvery { htmlFetcher.fetch(LISTING, any(), any(), any()) } returns
            FetchResult.Success(document = fixtureDocument("bigfeeling/bigfeeling-veranstaltungen.html", LISTING), etag = null, lastModified = null)
        coEvery { htmlFetcher.fetchDocument(any()) } answers { Jsoup.parse("<main></main>", firstArg<String>()) }
    }

    @Test
    fun `the arena importer reads its own cards and their pages, and flags a failed page`() =
        runTest {
            listed()
            coEvery { htmlFetcher.fetchDocument(OXO) } returns fixtureDocument("bigfeeling/bigfeeling-oxo-86.html", OXO)
            coEvery { htmlFetcher.fetchDocument(SUZI) } throws IllegalStateException("page down")

            val result = SArenaBernauWebsiteImporter(htmlFetcher).importEvents(LISTING)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events shouldHaveSize 12
            result.events.single { it.sourceUrl == OXO }.doorsTime shouldBe LocalTime.of(18, 30)
            result.events.single { it.sourceUrl == SUZI }.detailUnavailable shouldBe true
        }

    @Test
    fun `the Stadthalle and Ofenhaus importers read only their own cards`() =
        runTest {
            listed()

            (StadthalleAmSteintorWebsiteImporter(htmlFetcher).importEvents(LISTING) as ImportResult.Success).events shouldHaveSize 22
            (OfenhausAmGaswerkWebsiteImporter(htmlFetcher).importEvents(LISTING) as ImportResult.Success).events shouldHaveSize 1
        }

    private companion object {
        const val LISTING = "https://www.bigfeeling-events.de/de/veranstaltungen"
        const val OXO = "https://arena-bernau.de/de/event/weihnachtsmarkt-mit-der-familie-oxo-86"
        const val SUZI = "https://arena-bernau.de/de/event/suzi-quatro"
    }
}
