package de.norm.events.scraper.gutenberg100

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
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

/** Unit tests for [Gutenberg100WebsiteImporter]. */
class Gutenberg100WebsiteImporterTest {
    private lateinit var importer: Gutenberg100WebsiteImporter
    private val htmlFetcher: HtmlFetcher = mockk()
    private val sourceUrl = "https://www.gutenberg100.de/"

    @BeforeEach
    fun setUp() {
        importer = Gutenberg100WebsiteImporter(htmlFetcher)
        coEvery { htmlFetcher.fetch(sourceUrl, any(), any(), any()) } returns
            FetchResult.Success(
                document = fixtureDocument("gutenberg100/gutenberg100-overview.html", sourceUrl),
                etag = null,
                lastModified = null
            )
    }

    @Test
    fun `importEvents reads the whole programme from one page`() =
        runTest {
            val result = importer.importEvents(sourceUrl)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events shouldHaveSize 20
            result.complete shouldBe true
        }
}
