package de.norm.events.scraper.kulturhausbabelsberg

import de.norm.events.scraper.FetchResult
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.ImportResult
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.kotest.matchers.string.shouldStartWith
import io.kotest.matchers.types.shouldBeInstanceOf
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalTime

/** Unit tests for [KulturhausBabelsbergWebsiteImporter], with both saved listing pages and two event pages behind a mocked fetcher. */
class KulturhausBabelsbergWebsiteImporterTest {
    private val htmlFetcher: HtmlFetcher = mockk()
    private val importer = KulturhausBabelsbergWebsiteImporter(htmlFetcher)

    @Test
    fun `importEvents walks both listing pages and reads each night's page`() =
        runTest {
            coEvery { htmlFetcher.fetch(LISTING, any(), any(), any()) } returns
                FetchResult.Success(
                    document = fixtureDocument("kulturhausbabelsberg/kulturhausbabelsberg-veranstaltungen.html", LISTING),
                    etag = null,
                    lastModified = null
                )
            coEvery { htmlFetcher.fetchDocument(any()) } answers { Jsoup.parse("<main></main>", firstArg<String>()) }
            coEvery { htmlFetcher.fetchDocument(PAGE_2) } returns fixtureDocument("kulturhausbabelsberg/kulturhausbabelsberg-veranstaltungen-2.html", PAGE_2)
            coEvery { htmlFetcher.fetchDocument(GRANDY) } returns fixtureDocument("kulturhausbabelsberg/kulturhausbabelsberg-laura-grandy.html", GRANDY)
            coEvery { htmlFetcher.fetchDocument(PUPPETS) } returns fixtureDocument("kulturhausbabelsberg/kulturhausbabelsberg-drei-schweinchen.html", PUPPETS)

            val result = importer.importEvents(LISTING)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events shouldHaveSize 16
            val grandy = result.events.single { it.sourceUrl == GRANDY }
            grandy.doorsTime shouldBe LocalTime.of(19, 0)
            grandy.priceBoxOffice shouldBe BigDecimal("12.00")
            grandy.ticketUrl shouldBe "https://www.yesticket.org/event/de/jazzreihe-babelsberg-feat-laura-grandy-17-12-26/"
            grandy.description.shouldNotBeNull() shouldStartWith "Sängerin und Komponistin Laura Grandy"
            grandy.description.shouldNotBeNull() shouldNotContain "Reservierung"
            grandy.description.shouldNotBeNull() shouldContain "_**Nach dem Konzert findet eine Jamsession statt"
            result.events
                .single { it.sourceUrl == PUPPETS }
                .description
                .shouldNotBeNull() shouldNotContain "@"
        }

    private companion object {
        const val BASE = "https://kulturhausbabelsberg.de/de"
        const val LISTING = "$BASE/veranstaltungen/"
        const val PAGE_2 = "$BASE/veranstaltungen/?page_e206=2"
        const val GRANDY = "$BASE/veranstaltung/jazzreihe-babelsberg-feat-laura-grandy/"
        const val PUPPETS = "$BASE/veranstaltung/puppentheater-die-drei-schweinchen/"
    }
}
