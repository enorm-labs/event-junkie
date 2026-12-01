package de.norm.events.scraper.radialsystem

import de.norm.events.scraper.FetchResult
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.ImportResult
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.math.BigDecimal

class RadialsystemWebsiteImporterTest {
    private val htmlFetcher: HtmlFetcher = mockk()
    private val url = "https://www.radialsystem.de/de/programm/programm/"
    private val zweiland = "https://www.radialsystem.de/de/veranstaltungen/zweiland-12-2026/"

    @Test
    fun `reads the calendar and each production page once`() =
        runTest {
            coEvery { htmlFetcher.fetch(url, any(), any(), any()) } returns
                FetchResult.Success(document = fixtureDocument("radialsystem/radialsystem-overview.html", url), etag = "\"v1\"", lastModified = null)
            coEvery { htmlFetcher.fetchDocument(any()) } answers {
                fixtureDocument("radialsystem/radialsystem-zweiland.html", firstArg())
            }

            val result = RadialsystemWebsiteImporter(htmlFetcher).importEvents(url)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events shouldHaveSize 18
            result.events.filter { it.title == "Zweiland" }.all { it.pricePresale == BigDecimal("16") } shouldBe true
            coVerify(exactly = 5) { htmlFetcher.fetchDocument(any()) }
            coVerify(exactly = 1) { htmlFetcher.fetchDocument(match { it.startsWith(zweiland) }) }
        }

    @Test
    fun `returns no events for an empty calendar`() =
        runTest {
            coEvery { htmlFetcher.fetch(url, any(), any(), any()) } returns
                FetchResult.Success(document = Jsoup.parse("<html><body></body></html>", url), etag = null, lastModified = null)

            val result = RadialsystemWebsiteImporter(htmlFetcher).importEvents(url)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events shouldBe emptyList()
        }
}
