package de.norm.events.scraper.blokantine

import de.norm.events.event.EventType
import de.norm.events.scraper.detectFree
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotContain
import io.kotest.matchers.string.shouldStartWith
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import java.math.BigDecimal
import java.time.LocalTime

class BloKantineDetailPageScraperTest {
    private val scraper = BloKantineDetailPageScraper()

    private fun document(name: String) = fixtureDocument("blokantine/blokantine-detail-$name.html", "https://www.blo-ateliers.de/$name/")

    private fun scrape(name: String) = scraper.scrape(document(name), "https://www.blo-ateliers.de/$name/").shouldNotBeNull()

    @Test
    fun `reads the clocks, the text and the bands of a concert page`() {
        val event = scrape("about-bands")

        event.eventType shouldBe EventType.CONCERT.name
        event.doorsTime shouldBe LocalTime.of(20, 0)
        event.startTime shouldBe LocalTime.of(21, 0)
        event.artists.map { it.name } shouldContainExactly listOf("Joshburger", "The Somnambulist", "The Allers")
        event.description.shouldNotBeNull() shouldStartWith "Pink Noise, East Side Delta & Lockkunst e.V. present: BLAST CHRISTMAS!"
        event.description shouldNotContain "19/12/2026"
    }

    @Test
    fun `bills the acts of a title that lists them when the page has no list of bands`() {
        val event = scrape("running-order")

        event.artists.map { it.name } shouldContainExactly listOf("Krautfuzz", "Pyrolator", "Aidan Baker")
        event.doorsTime shouldBe LocalTime.of(19, 30)
    }

    @Test
    fun `bills only the band of a night with the band`() {
        val page = Jsoup.parse(page("Una Notte Dei Morti – with the Adriano Celentano Gebäckorchester", "doors: 19:30, start: 20:30"))

        scraper
            .scrape(page, PAGE_URL)
            .shouldNotBeNull()
            .artists
            .map { it.name } shouldContainExactly listOf("Adriano Celentano Gebäckorchester")
    }

    @Test
    fun `reads a ticket address typed into the text`() {
        val page = Jsoup.parse(page("pink noise presents: Aunt + Calgolla", "Tickets: https://www.tixforgigs.com/de-DE/Event/76629/aunt"))

        scraper.scrape(page, PAGE_URL).shouldNotBeNull().ticketUrl shouldBe "https://www.tixforgigs.com/de-DE/Event/76629/aunt"
    }

    @Test
    fun `reads the presale and door price and the ticket shop`() {
        val event = scrape("presale")

        event.pricePresale shouldBe BigDecimal("19")
        event.priceBoxOffice shouldBe BigDecimal("23")
        event.ticketUrl shouldBe "https://www.tixforgigs.com/Event/76925"
        // The title names the night, not an act.
        event.artists.shouldBeEmpty()
    }

    @Test
    fun `reads a door price alone`() {
        val event = scrape("door-price")

        event.priceBoxOffice shouldBe BigDecimal("15")
        event.artists.map { it.name } shouldContainExactly listOf("Kuyper", "Juke Cove")
    }

    @Test
    fun `keeps a sliding scale as the note and names the presenter of the title`() {
        val event = scrape("sliding-scale")

        event.priceNote shouldBe "Entrance: 10-20€, sliding scale"
        event.pricePresale.shouldBeNull()
        event.startTime shouldBe LocalTime.of(20, 0)
        event.doorsTime shouldBe LocalTime.of(19, 45)
        event.promoters shouldContainExactly listOf("Pablo Ulises")
    }

    @Test
    fun `types a film night by its tags and reads free entry`() {
        val event = scrape("screening")

        event.eventType shouldBe EventType.SCREENING.name
        event.priceNote shouldBe "Eintritt Frei / Free Entry"
        detectFree(priceNote = event.priceNote) shouldBe true
    }

    @ParameterizedTest
    @CsvSource("about-bands, false", "screening, false", "yoga, true", "garden-tour, true")
    fun `drops a class by its missing concert tag, and a tour that copied one by its title`(
        name: String,
        outOfScope: Boolean
    ) {
        scraper.isOutOfScope(document(name)) shouldBe outOfScope
    }

    private fun page(
        title: String,
        text: String
    ) = """<h1 class="document-title"><span class="front-mobile">$title</span></h1><div class="entry"><p>$text</p></div>"""

    private companion object {
        const val PAGE_URL = "https://www.blo-ateliers.de/a-night/"
    }
}
