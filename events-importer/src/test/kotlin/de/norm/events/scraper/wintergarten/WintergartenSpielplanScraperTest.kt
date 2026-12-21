package de.norm.events.scraper.wintergarten

import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.time.LocalDate

class WintergartenSpielplanScraperTest {
    private val baseUrl = "https://wintergarten-berlin.de/spielplan/"
    private val events = WintergartenSpielplanScraper().scrape(fixtureDocument("wintergarten/wintergarten-spielplan.html", baseUrl), baseUrl)

    @Test
    fun `folds the three long runs and keeps the other performances apart`() {
        events shouldHaveSize 8
        events.map { it.sourceId }.toSet() shouldHaveSize 8
        events.filter { it.endDate != null }.map { it.title }.toSet() shouldBe setOf("DISCO", "The 12 Tenors", "ZIMT & ZAUBER")
        events.single { it.title == "The 12 Tenors" }.eventDate shouldBe LocalDate.of(2027, 6, 15)
    }

    @Test
    fun `stores a run as one row without a start, a shop link or a status`() {
        val disco = events.single { it.title == "DISCO" }

        disco.sourceId shouldBe "wintergarten:disco"
        disco.sourceUrl shouldBe "https://wintergarten-berlin.de/shows-und-tickets/disco/"
        disco.endDate shouldBe LocalDate.of(2027, 3, 28)
        disco.startTime.shouldBeNull()
        disco.ticketUrl.shouldBeNull()
    }

    @Test
    fun `reads a single performance with its time, show page and shop`() {
        val show = events.first { it.title == "Schwarmintelligenz" }

        show.startTime.shouldNotBeNull()
        show.sourceUrl shouldBe "https://wintergarten-berlin.de/shows-und-tickets/schwarmintelligenz/"
        show.sourceId shouldBe "wintergarten:schwarmintelligenz-${show.eventDate}-${show.startTime.toString().replace(":", "")}"
        show.ticketUrl.shouldNotBeNull()
        show.endDate.shouldBeNull()
    }

    @Test
    fun `keeps the New Year's gala apart from the DISCO run`() {
        val gala = events.single { it.title == "DISCO – Silvester-Gala" }

        gala.eventDate shouldBe LocalDate.of(2026, 12, 31)
        gala.startTime.shouldNotBeNull()
        gala.sourceUrl shouldBe "https://wintergarten-berlin.de/shows-und-tickets/silvester-gala/"
    }
}
