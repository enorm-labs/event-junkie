package de.norm.events.scraper.kulturgiesserei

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
import java.math.BigDecimal

/** Unit tests for [KulturgiessereiWebsiteImporter], with the saved listing and event pages behind a mocked fetcher. */
class KulturgiessereiWebsiteImporterTest {
    private val htmlFetcher: HtmlFetcher = mockk()
    private val importer = KulturgiessereiWebsiteImporter(htmlFetcher)

    @Test
    fun `importEvents reads each night's page and flags a failed page`() =
        runTest {
            coEvery { htmlFetcher.fetch(LISTING, any(), any(), any()) } returns
                FetchResult.Success(
                    document = fixtureDocument("kulturgiesserei/kulturgiesserei-veranstaltungen.html", LISTING),
                    etag = null,
                    lastModified = null
                )
            coEvery { htmlFetcher.fetchDocument(any()) } answers { Jsoup.parse("<main></main>", firstArg<String>()) }
            coEvery { htmlFetcher.fetchDocument(ENGERLING) } returns fixtureDocument("kulturgiesserei/kulturgiesserei-engerling.html", ENGERLING)
            coEvery { htmlFetcher.fetchDocument(HERZBERG) } throws IllegalStateException("page down")

            val result = importer.importEvents(LISTING)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events shouldHaveSize 19
            result.events.single { it.sourceUrl == ENGERLING }.pricePresale shouldBe BigDecimal("25")
            val failed = result.events.single { it.sourceUrl == HERZBERG }
            failed.detailUnavailable shouldBe true
            failed.description.shouldBeNull()
        }

    private companion object {
        const val LISTING = "https://kulturgiesserei.de/veranstaltungen"
        const val ENGERLING = "https://kulturgiesserei.de/veranstaltung/Engerling_501_Tour_Abschlusskonzert/2221"
        const val HERZBERG = "https://kulturgiesserei.de/veranstaltung/Andre_Herzberg_LIVE/2233"
    }
}
