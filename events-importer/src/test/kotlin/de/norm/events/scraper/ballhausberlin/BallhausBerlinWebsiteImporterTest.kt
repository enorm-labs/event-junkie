package de.norm.events.scraper.ballhausberlin

import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.ImportResult
import de.norm.events.scraper.stubFetcher
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

class BallhausBerlinWebsiteImporterTest {
    private val htmlFetcher: HtmlFetcher = mockk()
    private val importer = BallhausBerlinWebsiteImporter(htmlFetcher)

    @Test
    fun `imports the dates page`() =
        runTest {
            stubFetcher(BALLHAUS_BERLIN_URL to "ballhausberlin/ballhausberlin-termine.html", fetcher = htmlFetcher)

            val result = importer.importEvents(BALLHAUS_BERLIN_URL)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events shouldHaveSize 77
        }

    @Test
    fun `the listing is the whole programme`() {
        importer.listsWholeProgramme shouldBe true
    }
}
