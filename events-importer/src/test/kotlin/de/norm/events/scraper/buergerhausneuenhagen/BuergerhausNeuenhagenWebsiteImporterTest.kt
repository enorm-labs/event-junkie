package de.norm.events.scraper.buergerhausneuenhagen

import de.norm.events.scraper.FetchResult
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.ImportResult
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test

/** Unit tests for [BuergerhausNeuenhagenWebsiteImporter], with the saved listing and event pages behind a mocked fetcher. */
class BuergerhausNeuenhagenWebsiteImporterTest {
    private val htmlFetcher: HtmlFetcher = mockk()
    private val importer = BuergerhausNeuenhagenWebsiteImporter(htmlFetcher)

    @Test
    fun `importEvents reads each night's page and flags a failed page`() =
        runTest {
            coEvery { htmlFetcher.fetch(LISTING, any(), any(), any()) } returns
                FetchResult.Success(
                    document = fixtureDocument("buergerhausneuenhagen/buergerhaus-neuenhagen-veranstaltungen.html", LISTING),
                    etag = null,
                    lastModified = null
                )
            coEvery { htmlFetcher.fetchDocument(any()) } answers { Jsoup.parse("<main></main>", firstArg<String>()) }
            coEvery { htmlFetcher.fetchDocument(KUNZE) } returns fixtureDocument("buergerhausneuenhagen/buergerhaus-neuenhagen-kunze.html", KUNZE)
            coEvery { htmlFetcher.fetchDocument(STERN_COMBO) } throws IllegalStateException("page down")

            val result = importer.importEvents(LISTING)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events shouldHaveSize 58
            result.events.single { it.sourceUrl == KUNZE }.promoters shouldBe listOf("MB-Konzerte GmbH")
            val failed = result.events.single { it.sourceUrl == STERN_COMBO }
            failed.detailUnavailable shouldBe true
            failed.description.shouldBeNull()
        }

    private companion object {
        const val BASE = "https://www.buergerhaus-neuenhagen.de/veranstaltungen"
        const val LISTING = "$BASE/index.php"
        const val KUNZE = "$BASE/2859195/2026/12/20/heinz-rudolf-kunze-konzert"
        const val STERN_COMBO = "$BASE/2870997/2026/12/29/stern-combo-meissen"
    }
}
