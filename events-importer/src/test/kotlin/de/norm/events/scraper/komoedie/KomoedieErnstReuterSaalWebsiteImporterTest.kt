package de.norm.events.scraper.komoedie

import de.norm.events.scraper.EventSource
import de.norm.events.scraper.FetchResult
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.ImportResult
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldStartWith
import io.kotest.matchers.types.shouldBeInstanceOf
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test

class KomoedieErnstReuterSaalWebsiteImporterTest {
    private val htmlFetcher: HtmlFetcher = mockk()
    private val importer = KomoedieErnstReuterSaalWebsiteImporter(htmlFetcher)
    private val sourceUrl = "https://www.komoedie-berlin.de/spielplan/index.html"

    @Test
    fun `keeps the guest season and walks on through the dark months`() =
        runTest {
            val february = "https://www.komoedie-berlin.de/spielplan/februar-2027.html"
            val may = "https://www.komoedie-berlin.de/spielplan/mai-2027.html"
            coEvery { htmlFetcher.fetch(sourceUrl, any(), any(), any()) } returns
                FetchResult.Success(document = fixtureDocument("komoedie/komoedie-januar-2027.html", sourceUrl), etag = null, lastModified = null)
            coEvery { htmlFetcher.fetchDocument(any()) } answers { Jsoup.parse("<html><body></body></html>", firstArg<String>()) }
            // February links May straight away here, so the walk also reads a month of the new house.
            coEvery { htmlFetcher.fetchDocument(february) } returns
                Jsoup.parse("""<div id="spielplan"></div><a class="monat_vor" href="./mai-2027.html">Mai</a>""", february)
            coEvery { htmlFetcher.fetchDocument(may) } returns fixtureDocument("komoedie/komoedie-mai-2027.html", may)

            val result = importer.importEvents(sourceUrl)

            result.shouldBeInstanceOf<ImportResult.Success>()
            importer.eventSource shouldBe EventSource.KOMOEDIE_ERNST_REUTER_SAAL
            result.events.size shouldBe 11
            result.events.forEach { it.sourceId shouldStartWith "komoedie_ernst_reuter_saal:" }
            result.events.filter { it.eventDate.year == 2027 && it.eventDate.monthValue == 5 }.shouldBeEmpty()
        }
}
