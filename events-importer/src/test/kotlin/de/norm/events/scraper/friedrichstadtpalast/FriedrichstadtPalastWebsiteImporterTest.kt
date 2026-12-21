package de.norm.events.scraper.friedrichstadtpalast

import de.norm.events.scraper.FetchResult
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.ImportResult
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.io.IOException

class FriedrichstadtPalastWebsiteImporterTest {
    private lateinit var importer: FriedrichstadtPalastWebsiteImporter
    private val htmlFetcher: HtmlFetcher = mockk()
    private val sourceUrl = "https://www.palast.berlin/gastspiele/"
    private val showUrl = "https://www.palast.berlin/show/blinded-by-delight/"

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
    fun `importEvents reads every guest performance and one run per Grand Show`() =
        runTest {
            coEvery { htmlFetcher.fetchDocument(showUrl) } returns
                fixtureDocument("friedrichstadtpalast/friedrichstadtpalast-show-blinded-by-delight.html", showUrl)

            val result = importer.importEvents(sourceUrl)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events shouldHaveSize 9
            result.events.count { it.endDate != null } shouldBe 1
            result.complete shouldBe true
            coVerify(exactly = 1) { htmlFetcher.fetchDocument(any()) }
        }

    @Test
    fun `a show page that fails keeps the guest shows and marks the run incomplete`() =
        runTest {
            coEvery { htmlFetcher.fetchDocument(showUrl) } throws IOException("connection reset")

            val result = importer.importEvents(sourceUrl)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events shouldHaveSize 8
            result.complete shouldBe false
        }
}
