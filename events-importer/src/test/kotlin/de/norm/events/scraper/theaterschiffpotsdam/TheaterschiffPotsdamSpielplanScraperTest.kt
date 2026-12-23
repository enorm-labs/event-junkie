package de.norm.events.scraper.theaterschiffpotsdam

import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import org.jsoup.nodes.Document
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import java.time.LocalDate
import java.time.LocalTime

/** Unit tests for [TheaterschiffPotsdamSpielplanScraper], against the saved `/spielplan/`. */
class TheaterschiffPotsdamSpielplanScraperTest {
    private val scraper = TheaterschiffPotsdamSpielplanScraper()
    private val events = scraper.scrape(listing(), LISTING)

    @Test
    fun `a card gives the date with the year of its month tag, the start, its own page and a sourceId per showing`() {
        val silvester = events.first()

        silvester.title shouldBe "Silvesterknaller"
        silvester.subtitle shouldBe "Akrobatik.. Jonglage.. Gesang.. Entertainement.. Magie.. Emotionen"
        silvester.eventDate shouldBe LocalDate.of(2026, 12, 31)
        silvester.startTime shouldBe LocalTime.of(17, 30)
        silvester.sourceUrl shouldBe "https://www.theaterschiff-potsdam.de/frei/silvesterknaller/"
        silvester.sourceId shouldBe "theaterschiff_potsdam:2026-12-31-1730"
        silvester.ticketUrl shouldBe "https://www.reservix.de/p/reservix/group/557119"
        silvester.imageUrl shouldBe "https://www.theaterschiff-potsdam.de/wp-content/uploads/2026/12/Silvesterknaller2026-3_cI.Luzan-1x1-hq-1024x1024.jpg"
    }

    @Test
    fun `every showing is read, January takes the next year, and a start without Uhr still parses`() {
        events shouldHaveSize 18
        events.map { it.sourceId }.distinct() shouldHaveSize 18
        events.first { it.title == "Herzlich willkommen Zutritt verboten" }.eventDate shouldBe LocalDate.of(2027, 1, 15)
        events.single { it.title == "Vergiss nie, dass ich dich liebe!" }.startTime shouldBe LocalTime.of(19, 0)
    }

    @Test
    fun `a mistyped day that collides with another showing moves to the day its weekday names`() {
        events
            .filter { it.title == "Herzlich willkommen Zutritt verboten" && it.eventDate.month.value == 1 && it.eventDate.dayOfMonth >= 29 }
            .map { it.eventDate.dayOfMonth to it.sourceUrl.substringAfterLast("verboten-") } shouldBe
            listOf(29 to "29/", 30 to "30/")
    }

    @Test
    fun `a mistyped weekday without a collision keeps the printed date`() {
        val document = listing()
        document.select("[data-elementor-type=loop-item]").drop(1).forEach { it.remove() }
        document.select(".elementor-element-d1311a0").forEach { it.text("Freitag, 31.12.") }

        scraper.scrape(document, LISTING).single().eventDate shouldBe LocalDate.of(2026, 12, 31)
    }

    @Test
    fun `a showing at another house is dropped`() {
        val document = listing()
        document.select(".elementor-element-d47db50").forEach { it.text("Französische Kirche Potsdam") }

        scraper.scrape(document, LISTING).shouldBeEmpty()
    }

    @ParameterizedTest(name = "{0} is {1}")
    @CsvSource(
        delimiter = '|',
        value = [
            "Silvesterknaller|SHOW",
            "Herzlich willkommen Zutritt verboten|SHOW",
            "Vergiss nie, dass ich dich liebe!|SHOW",
            "Skizze eines Sommers|READING"
        ]
    )
    fun `the format line, then the house's words, type the night`(
        title: String,
        type: String
    ) {
        events.first { it.title == title }.eventType shouldBe type
    }

    private fun listing(): Document = fixtureDocument("theaterschiffpotsdam/theaterschiffpotsdam-spielplan.html", LISTING)

    private companion object {
        const val LISTING = "https://www.theaterschiff-potsdam.de/spielplan/"
    }
}
