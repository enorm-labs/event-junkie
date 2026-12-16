package de.norm.events.scraper.theaterschiffpotsdam

import de.norm.events.common.BERLIN
import de.norm.events.event.ArtistRole
import de.norm.events.scraper.FetchResult
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.ImportResult
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldStartWith
import io.kotest.matchers.types.shouldBeInstanceOf
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime

/** Unit tests for [TheaterschiffPotsdamWebsiteImporter] and the production page, with both listing pages behind a mocked fetcher. */
class TheaterschiffPotsdamWebsiteImporterTest {
    private val htmlFetcher: HtmlFetcher = mockk()
    private val importer = TheaterschiffPotsdamWebsiteImporter(htmlFetcher, Clock.fixed(Instant.parse("2026-12-16T10:00:00Z"), BERLIN))

    @Test
    fun `importEvents walks both pages and fills each run from its production page`() =
        runTest {
            coEvery { htmlFetcher.fetch(LISTING, any(), any(), any()) } returns
                FetchResult.Success(
                    document = fixtureDocument("theaterschiffpotsdam/theaterschiffpotsdam-spielplan.html", LISTING),
                    etag = null,
                    lastModified = null
                )
            coEvery { htmlFetcher.fetchDocument(any()) } answers { Jsoup.parse("<main></main>", firstArg<String>()) }
            coEvery { htmlFetcher.fetchDocument(PAGE_2) } returns fixtureDocument("theaterschiffpotsdam/theaterschiffpotsdam-spielplan-2.html", PAGE_2)
            coEvery { htmlFetcher.fetchDocument(WILLKOMMEN) } returns fixtureDocument("theaterschiffpotsdam/theaterschiffpotsdam-willkommen.html", WILLKOMMEN)

            val result = importer.importEvents(LISTING)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events shouldHaveSize 19
            val run = result.events.filter { it.sourceUrl == WILLKOMMEN }
            run shouldHaveSize 10
            run.forEach {
                it.pricePresale shouldBe BigDecimal("26")
                it.priceBoxOffice shouldBe BigDecimal("29")
                it.description.shouldNotBeNull() shouldStartWith "Wo verläuft die unsichtbare Linie"
            }
        }

    @Test
    fun `a production page bills its credits, sets the doors for the start it names, and drops a run at another house`() {
        val production =
            TheaterschiffPotsdamProductionPageScraper().scrape(
                fixtureDocument("theaterschiffpotsdam/theaterschiffpotsdam-jazzzaubernacht.html", JAZZ)
            )

        production.shouldNotBeNull()
        production.place shouldBe "Französische Kirche Potsdam (Charlottenstraße 55-58, 14467 Potsdam)"
        production.artists.map { it.name } shouldBe listOf("Alexey Wagner", "Andrej Lakisov", "Ralf Benschu", "Jens Goldhardt")
        production.doorsByStart shouldBe mapOf(LocalTime.of(19, 30) to LocalTime.of(19, 0))
        production.applyTo(row()) shouldBe null
        production.copy(place = "Theaterschiff Potsdam").applyTo(row()).shouldNotBeNull().let {
            it.doorsTime shouldBe LocalTime.of(19, 0)
            it.pricePresale shouldBe BigDecimal("26")
            it.priceBoxOffice shouldBe BigDecimal("29")
            it.artists.first() shouldBe ScrapedArtist("Alexey Wagner", ArtistRole.HEADLINER)
        }
    }

    private fun row() =
        ScrapedEvent(
            title = "Jazz-Zaubernacht #3",
            eventDate = LocalDate.of(2026, 12, 18),
            startTime = LocalTime.of(19, 30),
            sourceUrl = JAZZ,
            sourceId = "theaterschiff_potsdam:jazzzaubernacht-3-2026-12-18-1930"
        )

    private companion object {
        const val BASE = "https://www.theaterschiff-potsdam.de"
        const val LISTING = "$BASE/spielplan-tickets/"
        const val PAGE_2 = "$BASE/spielplan-tickets/page/2/"
        const val WILLKOMMEN = "$BASE/repertoire-2/willkommen-oder-zutritt-verboten/"
        const val JAZZ = "$BASE/repertoire-2/jazzzaubernacht-3/"
    }
}
