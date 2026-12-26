package de.norm.events.scraper.incognito

import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.ImportResult
import de.norm.events.scraper.stubFetcher
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.types.shouldBeInstanceOf
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

class IncognitoWebsiteImporterTest {
    private val htmlFetcher: HtmlFetcher = mockk()
    private val importer = IncognitoWebsiteImporter(htmlFetcher)
    private val url = "https://incognito-berlin.com/?incognito_ansicht=programm"

    @Test
    fun `imports the programme page`() =
        runTest {
            stubFetcher(url to "incognito/incognito-programme.html", fetcher = htmlFetcher)

            val result = importer.importEvents(url)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events shouldHaveSize 27
        }
}
