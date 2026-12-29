package de.norm.events.scraper.leopoldbloom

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

class LeopoldBloomWebsiteImporterTest {
    private val htmlFetcher: HtmlFetcher = mockk()
    private val importer = LeopoldBloomWebsiteImporter(htmlFetcher)
    private val sourceUrl = "https://leopoldbloom.berlin/"

    @Test
    fun `importEvents reads the whole programme from the one-pager and keeps its validators`() =
        runTest {
            coEvery { htmlFetcher.fetch(sourceUrl, any(), any(), any()) } returns
                FetchResult.Success(
                    document = fixtureDocument("leopoldbloom/leopoldbloom-overview.html", sourceUrl),
                    etag = "\"6bd8-663c2ef53c78d\"",
                    lastModified = "Tue, 29 Dec 2026 10:05:50 GMT"
                )

            val result = importer.importEvents(sourceUrl)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events shouldHaveSize 15
            result.complete shouldBe true
            result.etag shouldBe "\"6bd8-663c2ef53c78d\""
        }
}
