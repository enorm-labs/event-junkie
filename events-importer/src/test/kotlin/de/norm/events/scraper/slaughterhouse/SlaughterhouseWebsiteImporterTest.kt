package de.norm.events.scraper.slaughterhouse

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

class SlaughterhouseWebsiteImporterTest {
    private val htmlFetcher: HtmlFetcher = mockk()
    private val importer = SlaughterhouseWebsiteImporter(htmlFetcher)
    private val url = "https://slaughterhouse-berlin.de/konzerte/"

    @Test
    fun `imports the programme with the page's validators`() =
        runTest {
            coEvery { htmlFetcher.fetch(url, any(), any(), any()) } returns
                FetchResult.Success(
                    document = fixtureDocument("slaughterhouse/slaughterhouse-konzerte.html", url),
                    etag = "\"slaughterhouse\"",
                    lastModified = "Thu, 08 Oct 2026 06:00:00 GMT"
                )

            val result = importer.importEvents(url)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events shouldHaveSize 11
            result.etag shouldBe "\"slaughterhouse\""
            result.lastModified shouldBe "Thu, 08 Oct 2026 06:00:00 GMT"
        }

    @Test
    fun `the listing is the whole programme and nothing past the entry page is fetched`() {
        importer.listsWholeProgramme shouldBe true
        importer.fetchesBeyondEntryPage shouldBe false
    }
}
