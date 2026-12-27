package de.norm.events.scraper.club119

import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.ImportResult
import de.norm.events.scraper.stubFetcher
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.types.shouldBeInstanceOf
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

class Club119WebsiteImporterTest {
    private val htmlFetcher: HtmlFetcher = mockk()
    private val importer = Club119WebsiteImporter(htmlFetcher)
    private val url = "https://119berlin.de/#programm"

    @Test
    fun `imports the homepage programme with its lineups`() =
        runTest {
            stubFetcher(url to "club119/club119-overview.html", fetcher = htmlFetcher)

            val result = importer.importEvents(url)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events shouldHaveSize 8
            result.events.first().artists shouldHaveSize 4
        }
}
