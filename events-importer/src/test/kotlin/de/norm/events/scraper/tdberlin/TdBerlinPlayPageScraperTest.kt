package de.norm.events.scraper.tdberlin

import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotContain
import io.kotest.matchers.string.shouldStartWith
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalTime

class TdBerlinPlayPageScraperTest {
    private val play =
        TdBerlinPlayPageScraper()
            .scrape(
                fixtureDocument("tdberlin/tdberlin-parad-ice.html", "https://td.berlin/stuecke/parad-ice")
            ).shouldNotBeNull()

    @Test
    fun `reads the text up to the credits`() {
        play.description.shouldNotBeNull() shouldStartWith "Der Klimawandel verschärft die Wohnraumproblematik radikal."
        play.description shouldNotContain "Künstlerische Leitung"
        play.description shouldNotContain "Kartenpreise"
    }

    @Test
    fun `gives a performance the lowest price, the price list, its photo and its shop link`() {
        val event =
            play.applyTo(
                ScrapedEvent(
                    title = "PARAD.ICE",
                    eventDate = LocalDate.of(2027, 1, 7),
                    startTime = LocalTime.of(20, 0),
                    sourceUrl = "https://td.berlin/stuecke/parad-ice",
                    sourceId = "td_berlin:3187"
                )
            )

        event.pricePresale shouldBe BigDecimal("10")
        event.priceNote shouldBe "25€ / 20€ / 15€ / 10€ (Solidarisches Preissystem)"
        event.imageUrl.shouldNotBeNull() shouldStartWith "https://td.berlin/cache/"
        event.ticketUrl shouldBe "https://tdberlin.reservix.de/p/reservix/group/559503"
        event.soldOut shouldBe false
        event.status shouldBe "SCHEDULED"
    }
}
