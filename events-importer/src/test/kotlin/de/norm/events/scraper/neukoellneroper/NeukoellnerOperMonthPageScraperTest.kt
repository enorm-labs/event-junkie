package de.norm.events.scraper.neukoellneroper

import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.LocalTime

class NeukoellnerOperMonthPageScraperTest {
    private val scraper = NeukoellnerOperMonthPageScraper()
    private val january = "https://www.neukoellneroper.de/spielplan/?month=1"
    private val march = "https://www.neukoellneroper.de/spielplan/?month=3"
    private val januaryRows = scraper.scrape(fixtureDocument("neukoellneroper/neukoellner-oper-month-1.html", january), january)
    private val marchRows = scraper.scrape(fixtureDocument("neukoellneroper/neukoellner-oper-month-3.html", march), march)

    @Test
    fun `reads every performance of the month`() {
        januaryRows.size shouldBe 9
        marchRows.size shouldBe 14
        (januaryRows + marchRows).map { it.sourceId }.toSet().size shouldBe 23
    }

    @Test
    fun `reads a performance with its shop link`() {
        val premiere = januaryRows.first { it.eventDate == LocalDate.of(2027, 1, 28) }

        premiere.title shouldBe "Blue Hour"
        premiere.startTime shouldBe LocalTime.of(20, 0)
        premiere.sourceUrl shouldBe "https://www.neukoellneroper.de/performance/blue-hour/"
        premiere.sourceId shouldBe "neukoellner_oper:blue-hour-2027-01-28-2000"
        premiere.ticketUrl shouldBe "https://neukoellner-oper-webshop.tkt-datacenter.net/de/veranstaltung/aff3dc4a-73a0-4ab6-b456-8c2687e4944e/1610"
        premiere.soldOut shouldBe false
        premiere.free shouldBe false
    }

    @Test
    fun `reads a sold-out performance without its note`() {
        val bowie = januaryRows.first { it.eventDate == LocalDate.of(2027, 1, 16) }

        bowie.title shouldBe "DARK CHRISTMAS: David Bowie"
        bowie.soldOut shouldBe true
        bowie.ticketUrl shouldBe null
        bowie.statusNote shouldBe null
    }

    @Test
    fun `reads a free performance and keeps its registration note`() {
        val free = marchRows.first { it.eventDate == LocalDate.of(2027, 3, 9) }

        free.startTime shouldBe LocalTime.of(12, 0)
        free.free shouldBe true
        free.statusNote shouldBe "Die Veranstaltung ist kostenfrei; wir bitten um Anmeldung bis zum 28.2.2027."
    }
}
