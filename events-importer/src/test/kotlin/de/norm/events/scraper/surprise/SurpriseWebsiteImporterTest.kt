package de.norm.events.scraper.surprise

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

class SurpriseWebsiteImporterTest {
    private lateinit var importer: SurpriseWebsiteImporter
    private val htmlFetcher: HtmlFetcher = mockk()
    private val sourceUrl = "https://surprise-berlin.de/events-programs.php"

    @BeforeEach
    fun setUp() {
        importer = SurpriseWebsiteImporter(htmlFetcher)
        coEvery { htmlFetcher.fetch(sourceUrl, any(), any(), any()) } returns
            FetchResult.Success(
                document = fixtureDocument("surprise/surprise-overview.html", sourceUrl),
                etag = "\"4cbe-surprise\"",
                lastModified = "Sat, 26 Dec 2026 09:00:00 GMT"
            )
    }

    @Test
    fun `importEvents reads every night from one page`() =
        runTest {
            val result = importer.importEvents(sourceUrl)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events shouldHaveSize 4
            result.events.map { it.sourceId } shouldBe
                listOf("surprise:2026-12-24", "surprise:2026-12-25", "surprise:2026-12-26", "surprise:2026-12-31")
        }
}
