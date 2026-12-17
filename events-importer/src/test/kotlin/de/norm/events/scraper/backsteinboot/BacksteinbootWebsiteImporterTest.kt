package de.norm.events.scraper.backsteinboot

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

class BacksteinbootWebsiteImporterTest {
    private val sourceUrl = "https://backsteinboot.org/program-(landing-page)-1"
    private val htmlFetcher: HtmlFetcher = mockk()

    @Test
    fun `importEvents reads the programme page and keeps its validators`() =
        runTest {
            coEvery { htmlFetcher.fetch(sourceUrl, any(), any()) } returns
                FetchResult.Success(fixtureDocument("backsteinboot/backsteinboot-programme.html", sourceUrl), etag = "\"bsb\"", lastModified = null)

            val result = BacksteinbootWebsiteImporter(htmlFetcher).importEvents(sourceUrl)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events shouldHaveSize 2
            result.etag shouldBe "\"bsb\""
        }
}
