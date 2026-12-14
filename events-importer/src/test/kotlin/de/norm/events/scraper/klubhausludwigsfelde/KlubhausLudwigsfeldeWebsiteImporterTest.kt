package de.norm.events.scraper.klubhausludwigsfelde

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

/** Unit tests for [KlubhausLudwigsfeldeWebsiteImporter]. */
class KlubhausLudwigsfeldeWebsiteImporterTest {
    private lateinit var importer: KlubhausLudwigsfeldeWebsiteImporter
    private val htmlFetcher: HtmlFetcher = mockk()
    private val sourceUrl = "https://www.klubhaus-ludwigsfelde.de/programmuebersicht"

    @BeforeEach
    fun setUp() {
        importer = KlubhausLudwigsfeldeWebsiteImporter(htmlFetcher)
        coEvery { htmlFetcher.fetch(sourceUrl, any(), any(), any()) } returns
            FetchResult.Success(
                document = fixtureDocument("klubhausludwigsfelde/klubhausludwigsfelde-programmuebersicht.html", sourceUrl),
                etag = "\"wix-klubhaus\"",
                lastModified = "Mon, 14 Dec 2026 22:00:00 GMT"
            )
    }

    @Test
    fun `importEvents reads every in-scope date from the programme page`() =
        runTest {
            val result = importer.importEvents(sourceUrl)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events shouldHaveSize 20
            result.complete shouldBe true
        }
}
