package de.norm.events.scraper.supamolly

import de.norm.events.scraper.FetchResult
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.ImportResult
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.types.shouldBeInstanceOf
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.jsoup.Jsoup
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

/**
 * Unit tests for [SupamollyWebsiteImporter].
 */
class SupamollyWebsiteImporterTest {
    private lateinit var importer: SupamollyWebsiteImporter
    private val htmlFetcher: HtmlFetcher = mockk()
    private val sourceUrl = "https://www.supamolly.de/?p=programm"

    @BeforeEach
    fun setUp() {
        importer = SupamollyWebsiteImporter(htmlFetcher)
        val document = fixtureDocument("supamolly/supamolly-overview-2026-10.html", sourceUrl)

        coEvery { htmlFetcher.fetch(sourceUrl, any(), any()) } returns
            FetchResult.Success(
                document = document,
                etag = "\"abc123\"",
                lastModified = "Wed, 29 Jul 2026 19:08:20 GMT"
            )
    }

    @Test
    fun `importEvents extracts all events from fixture`() =
        runTest {
            val result = importer.importEvents(sourceUrl)
            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events shouldHaveSize 10
        }

    @Test
    fun `importEvents returns empty list for page without events`() =
        runTest {
            val emptyDoc = Jsoup.parse("<html><body><table class='progtab'></table></body></html>", sourceUrl)
            coEvery { htmlFetcher.fetch(sourceUrl, any(), any()) } returns
                FetchResult.Success(document = emptyDoc, etag = null, lastModified = null)

            val result = importer.importEvents(sourceUrl)
            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events shouldHaveSize 0
        }
}
