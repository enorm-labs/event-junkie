package de.norm.events.scraper.kugelbar

import de.norm.events.scraper.FetchResult
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.ImportResult
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.types.shouldBeInstanceOf
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

class KugelbarWebsiteImporterTest {
    private val htmlFetcher: HtmlFetcher = mockk()
    private val importer = KugelbarWebsiteImporter(htmlFetcher)
    private val sourceUrl = "https://kugelbar.berlin/neues/"

    @Test
    fun `importEvents reads the listing in one request`() =
        runTest {
            coEvery { htmlFetcher.fetch(sourceUrl, any(), any()) } returns
                FetchResult.Success(document = fixtureDocument("kugelbar/kugelbar-overview.html", sourceUrl), etag = null, lastModified = null)

            val result = importer.importEvents(sourceUrl)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events shouldHaveSize 29
        }
}
