package de.norm.events.scraper.theaterschiffpotsdam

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
import java.time.LocalDate
import java.time.LocalTime

/** Unit tests for [TheaterschiffPotsdamWebsiteImporter] and a showing's page, with the listing behind a mocked fetcher. */
class TheaterschiffPotsdamWebsiteImporterTest {
    private val htmlFetcher: HtmlFetcher = mockk()
    private val importer = TheaterschiffPotsdamWebsiteImporter(htmlFetcher)

    @Test
    fun `importEvents reads the listing and fills a showing from its own page`() =
        runTest {
            coEvery { htmlFetcher.fetch(LISTING, any(), any(), any()) } returns
                FetchResult.Success(
                    document = fixtureDocument("theaterschiffpotsdam/theaterschiffpotsdam-spielplan.html", LISTING),
                    etag = null,
                    lastModified = null
                )
            coEvery { htmlFetcher.fetchDocument(any()) } answers { Jsoup.parse("<main></main>", firstArg<String>()) }
            coEvery { htmlFetcher.fetchDocument(WILLKOMMEN) } returns
                fixtureDocument("theaterschiffpotsdam/theaterschiffpotsdam-herzlich-willkommen-17a.html", WILLKOMMEN)

            val result = importer.importEvents(LISTING)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events shouldHaveSize 18
            val showing = result.events.single { it.sourceUrl == WILLKOMMEN }
            showing.pricePresale shouldBe BigDecimal("26")
            showing.priceBoxOffice shouldBe BigDecimal("29")
            showing.description.shouldNotBeNull() shouldStartWith "Wo verläuft die unsichtbare Linie"
            showing.artists.first() shouldBe ScrapedArtist("Luchanna", ArtistRole.HEADLINER)
        }

    @Test
    fun `a showing's page bills the performers after Mit, leaving the director out`() {
        val production = page("theaterschiffpotsdam-herzlich-willkommen-17a.html", WILLKOMMEN)

        production.place shouldBe "Theaterschiff Potsdam"
        production.artists.map { it.name } shouldBe
            listOf("Luchanna", "Alexander Novak", "Sarah Hofmann", "Actoniya Glass", "the Halfes", "Maxim Voronin", "Duo LazAria")
    }

    @Test
    fun `a reading's page bills both readers, and its prices fill the row`() {
        val production = page("theaterschiffpotsdam-skizze-eines-sommers.html", SKIZZE)

        production.artists.map { it.name } shouldBe listOf("Isabell Gerschke", "Christian Näthe")
        production.applyTo(row()).shouldNotBeNull().let {
            it.pricePresale shouldBe BigDecimal("26")
            it.priceBoxOffice shouldBe BigDecimal("29")
            it.doorsTime shouldBe null
            it.priceNote shouldBe null
        }
    }

    @Test
    fun `a credits line without Mit bills every name, and its closing u_A_ is no act`() {
        page("theaterschiffpotsdam-silvesterknaller.html", SILVESTER).artists.map { it.name } shouldBe listOf("Ivan Luzan", "Luchanna", "Duo LazAria")
    }

    @Test
    fun `a tiered presale stores its cheapest tier and names every tier in the note`() {
        val production = page("theaterschiffpotsdam-silvesterknaller.html", SILVESTER)

        production.prices.presale shouldBe BigDecimal("28")
        production.priceNote shouldBe
            "Vorverkauf: 38 € (Erwachsene) / 28 € (Kinder bis 16 Jahre) Kinder bis 5 Jahren erhalten freien Eintritt ohne Sitzplatzanspruch." +
            " · Abendkasse: keine Abendkasse"
        production.applyTo(row()).shouldNotBeNull().priceNote shouldBe production.priceNote
    }

    @Test
    fun `a page that names another house drops the row`() {
        page("theaterschiffpotsdam-skizze-eines-sommers.html", SKIZZE).copy(place = "Französische Kirche Potsdam").applyTo(row()) shouldBe null
    }

    private fun page(
        fixture: String,
        url: String
    ) = TheaterschiffPotsdamProductionPageScraper().scrape(fixtureDocument("theaterschiffpotsdam/$fixture", url)).shouldNotBeNull()

    private fun row() =
        ScrapedEvent(
            title = "Skizze eines Sommers",
            eventDate = LocalDate.of(2027, 2, 19),
            startTime = LocalTime.of(19, 30),
            sourceUrl = SKIZZE,
            sourceId = "theaterschiff_potsdam:2027-02-19-1930"
        )

    private companion object {
        const val BASE = "https://www.theaterschiff-potsdam.de"
        const val LISTING = "$BASE/spielplan/"
        const val WILLKOMMEN = "$BASE/frei/herzlich-willkommen-zutritt-verboten-17a/"
        const val SKIZZE = "$BASE/frei/skizze-eines-sommers-02-19/"
        const val SILVESTER = "$BASE/frei/silvesterknaller/"
    }
}
