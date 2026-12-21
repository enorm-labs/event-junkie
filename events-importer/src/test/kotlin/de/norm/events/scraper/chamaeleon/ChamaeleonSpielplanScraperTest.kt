package de.norm.events.scraper.chamaeleon

import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.time.LocalDate

class ChamaeleonSpielplanScraperTest {
    private val baseUrl = "https://chamaeleonberlin.com/de/spielplan/"
    private val events = ChamaeleonSpielplanScraper().scrape(fixtureDocument("chamaeleon/chamaeleon-spielplan.html", baseUrl), baseUrl)

    @Test
    fun `folds each show into one run and keeps New Year's Eve apart`() {
        events shouldHaveSize 4
        events.filter { it.endDate != null }.map { it.title }.toSet() shouldBe setOf("Kintsugi", "North of Now", "Ten Thousand Hours")
    }

    @Test
    fun `stores a run from its first listed day to its last, keyed on the show page`() {
        val kintsugi = events.single { it.title == "Kintsugi" }

        kintsugi.sourceId shouldBe "chamaeleon:kintsugi-berlin"
        kintsugi.sourceUrl shouldBe "https://chamaeleonberlin.com/de/shows/kintsugi-berlin/"
        kintsugi.subtitle shouldBe "Machine de Cirque"
        events.single { it.title == "North of Now" }.subtitle shouldBe "Circa"
        kintsugi.eventDate shouldBe LocalDate.of(2026, 12, 22)
        kintsugi.endDate.shouldNotBeNull()
        kintsugi.startTime.shouldBeNull()
        kintsugi.ticketUrl.shouldBeNull()
        kintsugi.pricePresale.shouldBeNull()
        kintsugi.soldOut shouldBe false
    }

    @Test
    fun `reads the one-off performance with its time, price and shop`() {
        val silvester = events.single { it.title == "Silvester im Chamäleon" }

        silvester.eventDate shouldBe LocalDate.of(2026, 12, 31)
        silvester.startTime.shouldNotBeNull()
        silvester.sourceId shouldBe "chamaeleon:silvester-im-chamaleon-berlin-2026-12-31-${silvester.startTime.toString().replace(":", "")}"
        silvester.ticketUrl.shouldNotBeNull()
        silvester.pricePresale?.toInt() shouldBe 189
        silvester.endDate.shouldBeNull()
    }
}
