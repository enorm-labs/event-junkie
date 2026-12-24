package de.norm.events.scraper.theaterderkleinenform

import de.norm.events.scraper.ImportResult
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.fixtureDocument
import de.norm.events.scraper.stubFetcher
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldStartWith
import io.kotest.matchers.types.shouldBeInstanceOf
import io.mockk.coEvery
import io.mockk.coVerify
import kotlinx.coroutines.test.runTest
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.time.LocalDate

class TheaterDerKleinenFormWebsiteImporterTest {
    private val sourceUrl = "https://www.theater-der-kleinen-form.de/"
    private val auguste = "https://www.theater-der-kleinen-form.de/auguste_stueckbeschreibung.htm"
    private val holle = "https://www.theater-der-kleinen-form.de/holle_stueckbeschreibung.htm"
    private val htmlFetcher =
        stubFetcher(
            sourceUrl to "theaterderkleinenform/tdkf-home.html",
            auguste to "theaterderkleinenform/tdkf-auguste.html",
            holle to "theaterderkleinenform/tdkf-holle.html"
        ).also { fetcher ->
            coEvery { fetcher.fetchDocument(match { it !in setOf(sourceUrl, auguste, holle) }) } answers
                { Jsoup.parse("<html><body></body></html>", firstArg<String>()) }
        }
    private val importer = TheaterDerKleinenFormWebsiteImporter(htmlFetcher)

    @Test
    fun `reads each play page once for its subtitle, text and photo`() =
        runTest {
            val result = importer.importEvents(sourceUrl)

            result.shouldBeInstanceOf<ImportResult.Success>()
            val show = result.events.first { it.sourceUrl == auguste }
            show.subtitle shouldBe "Puppentheater für Kinder ab 3 J."
            val text = show.description.shouldNotBeNull()
            text shouldStartWith "Der Sänger und Familienvater"
            text shouldContain "eine große Freundschaft"
            text shouldContain "Spiel und Umsetzung: Evelyn Geller"
            show.imageUrl shouldBe "https://www.theater-der-kleinen-form.de/pics/Presse%20Auguste%203%20k.jpg"
            coVerify(exactly = 1) { htmlFetcher.fetchDocument(holle) }
        }

    @Test
    fun `leaves a guest play on the home page without the home page's text`() =
        runTest {
            val result = importer.importEvents(sourceUrl)

            result.shouldBeInstanceOf<ImportResult.Success>()
            val guest = result.events.first { it.title == "Papiertiger" }
            guest.description shouldBe null
            guest.imageUrl shouldBe null
        }

    @Test
    fun `bills the guest company that a play page names`() {
        val url = "https://www.theater-der-kleinen-form.de/niyar_stueckbeschreibung.htm"
        val page = TheaterDerKleinenFormPlayPage.parse(fixtureDocument("theaterderkleinenform/tdkf-niyar.html", url))
        val event = ScrapedEvent(title = "Niyar", eventDate = LocalDate.of(2027, 3, 1), sourceUrl = url, sourceId = "theater_der_kleinen_form:niyar")

        val read = page.applyTo(event)

        read.artists.map { it.name } shouldBe listOf("Maayan Iungman")
        read.subtitle shouldBe "A Paper Tale"
        read.description.shouldNotBeNull() shouldStartWith "In einem Berg aus weißem Papier"
    }

    @Test
    fun `drops the subtitle of a page whose heading names another play, and keeps its text with the sharp s repaired`() {
        val url = "https://www.theater-der-kleinen-form.de/kroko_stueckbeschreibung.htm"
        val page = TheaterDerKleinenFormPlayPage.parse(fixtureDocument("theaterderkleinenform/tdkf-kroko.html", url))
        val event =
            ScrapedEvent(
                title = "Das sehr unfreundliche Krokodil",
                eventDate = LocalDate.of(2027, 3, 6),
                sourceUrl = url,
                sourceId = "theater_der_kleinen_form:kroko"
            )

        val read = page.applyTo(event)

        read.subtitle shouldBe null
        val text = read.description.shouldNotBeNull()
        text shouldStartWith "Das ist mein Fluss"
        text shouldContain "einen großen Bogen"
    }
}
