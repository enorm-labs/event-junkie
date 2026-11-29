package de.norm.events.scraper.eighthundreda

import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.ImportResult
import de.norm.events.scraper.stubFetcher
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

class EightHundredAWebsiteImporterTest {
    private val htmlFetcher: HtmlFetcher = mockk()
    private val importer = EightHundredAWebsiteImporter(htmlFetcher)
    private val url = "https://www.800aberlin.com/"

    @Test
    fun `imports the home page calendar`() =
        runTest {
            stubFetcher(url to "eighthundreda/800a-home.html", fetcher = htmlFetcher)

            val result = importer.importEvents(url)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events shouldHaveSize 31
        }

    @Test
    fun `the listing is not the whole programme`() {
        importer.listsWholeProgramme shouldBe false
    }
}
