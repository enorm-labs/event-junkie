package de.norm.events.scraper.stadthallefalkensee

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

/** Unit tests for [StadthalleFalkenseeWebsiteImporter], with the saved listing behind a mocked fetcher. */
class StadthalleFalkenseeWebsiteImporterTest {
    private val htmlFetcher: HtmlFetcher = mockk()
    private val importer = StadthalleFalkenseeWebsiteImporter(htmlFetcher)

    @Test
    fun `importEvents reads the whole programme from the one page`() =
        runTest {
            coEvery { htmlFetcher.fetch(LISTING, any(), any(), any()) } returns
                FetchResult.Success(
                    document = fixtureDocument("stadthallefalkensee/stadthallefalkensee-veranstaltungen.html", LISTING),
                    etag = null,
                    lastModified = null
                )

            val result = importer.importEvents(LISTING)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events shouldHaveSize 22
        }

    private companion object {
        const val LISTING = "https://stadthalle-falkensee.de/veranstaltungen/"
    }
}
