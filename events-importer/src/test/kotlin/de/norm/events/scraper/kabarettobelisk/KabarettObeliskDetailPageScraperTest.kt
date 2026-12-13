package de.norm.events.scraper.kabarettobelisk

import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldStartWith
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalTime

class KabarettObeliskDetailPageScraperTest {
    private fun scrape(
        fixture: String,
        url: String
    ) = KabarettObeliskDetailPageScraper().scrape(fixtureDocument("kabarettobelisk/kabarettobelisk-detail-$fixture.html", url), url)

    private val ranzUrl =
        "https://www.reservix.de/tickets-wir-schenken-uns-nichts-michael-ranz-und-edgar-may-in-potsdam-kabarett-obelisk--satire-theater-potsdam-am-15-12-2026/e2610536"

    @Test
    fun `reads the start, the blurb and the cheapest ticket`() {
        val event = scrape("ranz-may", ranzUrl).shouldNotBeNull()
        event.sourceId shouldBe "kabarett_obelisk:2610536"
        event.eventDate shouldBe LocalDate.of(2026, 12, 15)
        event.startTime shouldBe LocalTime.of(19, 30)
        event.pricePresale shouldBe BigDecimal("28.60")
        event.description.shouldNotBeNull() shouldStartWith "Wie schon Loriot wußte: Früher war mehr\nLametta"
    }

    @Test
    fun `keeps a blank line of the blurb as a paragraph break`() {
        val url = "https://www.reservix.de/tickets-das-dschungelcamp-in-sanssouci/e2610438"
        val event = scrape("dschungelcamp", url).shouldNotBeNull()
        val description = event.description.shouldNotBeNull()
        description shouldStartWith "Gehobene Unterhaltung\nKABARETT OBELISK mit Bella Liere"
        description shouldContain "NEUES PROGRAMM:\n\nDAS DSCHUNGELCAMP IN SANSSOUCI"
    }
}
