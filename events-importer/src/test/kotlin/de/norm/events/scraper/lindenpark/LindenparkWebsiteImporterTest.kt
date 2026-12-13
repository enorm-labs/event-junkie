package de.norm.events.scraper.lindenpark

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
import java.time.LocalTime

/** Unit tests for [LindenparkWebsiteImporter], with the saved list and event pages behind a mocked fetcher. */
class LindenparkWebsiteImporterTest {
    private val htmlFetcher: HtmlFetcher = mockk()
    private val importer = LindenparkWebsiteImporter(htmlFetcher)

    @Test
    fun `importEvents reads each night's page, drops the market and flags a failed page`() =
        runTest {
            coEvery { htmlFetcher.fetch(LISTING, any(), any(), any()) } returns
                FetchResult.Success(document = fixtureDocument("lindenpark/lindenpark-veranstaltungen.html", LISTING), etag = null, lastModified = null)
            coEvery { htmlFetcher.fetchDocument(any()) } answers { Jsoup.parse("<main></main>", firstArg<String>()) }
            coEvery { htmlFetcher.fetchDocument(CASTLE_RAT) } returns fixtureDocument("lindenpark/lindenpark-castle-rat.html", CASTLE_RAT)
            coEvery { htmlFetcher.fetchDocument(FLOHMARKT) } returns fixtureDocument("lindenpark/lindenpark-flohmarkt.html", FLOHMARKT)
            coEvery { htmlFetcher.fetchDocument(X_MAS_PARTY) } throws IllegalStateException("page down")

            val result = importer.importEvents(LISTING)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events shouldHaveSize 47
            result.events.single { it.sourceUrl == CASTLE_RAT }.startTime shouldBe LocalTime.of(20, 0)
            result.events.none { it.sourceUrl == FLOHMARKT } shouldBe true
            val failed = result.events.single { it.sourceUrl == X_MAS_PARTY }
            failed.detailUnavailable shouldBe true
            failed.startTime.shouldBeNull()
        }

    private companion object {
        const val LISTING = "https://lindenpark.de/veranstaltungen/"
        const val CASTLE_RAT = "https://lindenpark.de/events/castle-rat-summon-the-beasts-european-tour-2027/"
        const val FLOHMARKT = "https://lindenpark.de/events/familienflohmarkt-januar-2027/"
        const val X_MAS_PARTY = "https://lindenpark.de/events/potsdams-grosse-x-mas-party/"
    }
}
