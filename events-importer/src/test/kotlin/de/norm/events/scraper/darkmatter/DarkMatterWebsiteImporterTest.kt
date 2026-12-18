package de.norm.events.scraper.darkmatter

import de.norm.events.scraper.FetchResult
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.ImportResult
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldStartWith
import io.kotest.matchers.types.shouldBeInstanceOf
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

class DarkMatterWebsiteImporterTest {
    private val htmlFetcher: HtmlFetcher = mockk()
    private val importer = DarkMatterWebsiteImporter(htmlFetcher)
    private val url = "https://www.darkmatter.berlin/programm"
    private val englishUrl = "https://en.darkmatter.berlin/programm"

    @Test
    fun `imports the programme with the page's validators and the English blurb`() =
        runTest {
            val page = fixtureDocument("darkmatter/darkmatter-programm.html", url)
            coEvery { htmlFetcher.fetch(url, any(), any(), any()) } returns
                FetchResult.Success(document = page, etag = "\"darkmatter\"", lastModified = null)
            coEvery { htmlFetcher.fetchDocument(englishUrl) } returns fixtureDocument("darkmatter/darkmatter-programm-en.html", englishUrl)

            val result = importer.importEvents(url)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events shouldHaveSize 1
            result.events.single().sourceId shouldBe "dark_matter:winterlights-26"
            result.events.single().descriptionAlt!! shouldStartWith "For many Berliners, it has already been a beloved holiday tradition."
            result.etag shouldBe "\"darkmatter\""
        }
}
