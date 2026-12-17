package de.norm.events.scraper.capitolkw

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
import org.junit.jupiter.api.Test

class CapitolKwWebsiteImporterTest {
    private val htmlFetcher: HtmlFetcher = mockk()
    private val importer = CapitolKwWebsiteImporter(htmlFetcher)
    private val url = "https://www.capitol-kw.de/reihe/S2/Kulturb%26uuml%3Bhne"

    @Test
    fun `imports the series with the page's validators`() =
        runTest {
            val page = fixtureDocument("capitolkw/capitol-kulturbuehne.html", url)
            coEvery { htmlFetcher.fetch(url, any(), any(), any()) } returns
                FetchResult.Success(document = page, etag = "\"capitol\"", lastModified = "Thu, 17 Dec 2026 06:00:00 GMT")

            val result = importer.importEvents(url)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events shouldHaveSize 5
            result.etag shouldBe "\"capitol\""
        }
}
