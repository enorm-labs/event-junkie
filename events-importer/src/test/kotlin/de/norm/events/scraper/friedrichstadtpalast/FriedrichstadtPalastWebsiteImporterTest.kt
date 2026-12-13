package de.norm.events.scraper.friedrichstadtpalast

import de.norm.events.scraper.FetchResult
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.ImportResult
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.types.shouldBeInstanceOf
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

/** Unit tests for [FriedrichstadtPalastWebsiteImporter]. */
class FriedrichstadtPalastWebsiteImporterTest {
    private lateinit var importer: FriedrichstadtPalastWebsiteImporter
    private val htmlFetcher: HtmlFetcher = mockk()
    private val sourceUrl = "https://www.palast.berlin/gastspiele/"

    @BeforeEach
    fun setUp() {
        importer = FriedrichstadtPalastWebsiteImporter(htmlFetcher)
        coEvery { htmlFetcher.fetch(sourceUrl, any(), any(), any()) } returns
            FetchResult.Success(
                document = fixtureDocument("friedrichstadtpalast/friedrichstadtpalast-gastspiele.html", sourceUrl),
                etag = "\"palast-gastspiele\"",
                lastModified = "Sat, 17 Oct 2026 04:00:00 GMT"
            )
    }

    @Test
    fun `importEvents reads every performance from one page`() =
        runTest {
            val result = importer.importEvents(sourceUrl)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events shouldHaveSize 8
        }
}
