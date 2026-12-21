package de.norm.events.scraper.berlinerensemble

import de.norm.events.event.EventType
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldNotBeEmpty
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.LocalTime

class BerlinerEnsembleSpielplanScraperTest {
    private val baseUrl = "https://www.berliner-ensemble.de/spielplan"
    private val events = BerlinerEnsembleSpielplanScraper().scrape(fixtureDocument("berlinerensemble/berliner-ensemble-spielplan.html", baseUrl), baseUrl)
    private val lastPage =
        BerlinerEnsembleSpielplanScraper().scrape(
            fixtureDocument("berlinerensemble/berliner-ensemble-spielplan-page3.html", "$baseUrl?page=3"),
            "$baseUrl?page=3"
        )

    @Test
    fun `reads a play with its times, stage, byline and seat category`() {
        val play = events.first { it.title == "Ein wenig Licht. Und diese Ruhe." }

        play.eventType shouldBe EventType.SHOW.name
        play.eventDate shouldBe LocalDate.of(2026, 12, 22)
        play.startTime shouldBe LocalTime.of(19, 30)
        play.endTime shouldBe LocalTime.of(21, 15)
        play.endDate shouldBe play.eventDate
        play.room shouldBe "Neues Haus"
        play.subtitle shouldBe "Von Sibylle Berg"
        play.sourceId shouldBe "berliner_ensemble:ein-wenig-licht-und-diese-ruhe-2026-12-22-1930"
        play.ticketUrl shouldBe "https://berliner-ensemble.eventim-inhouse.de/webshop/webticket/shop?event=16091"
        play.pricePresale.shouldBeNull()
    }

    @Test
    fun `leaves out the guided tours and the Einblicke sessions`() {
        (events + lastPage).filter { "Führung" in it.title || it.title.startsWith("Einblicke:") }.shouldBeEmpty()
    }

    @Test
    fun `marks a sold-out performance and reads every page alike`() {
        events.filter { it.soldOut }.shouldNotBeEmpty()
        lastPage.shouldNotBeEmpty()
        lastPage.map { it.sourceId }.toSet().size shouldBe lastPage.size
    }

    @Test
    fun `types readings, talks and concerts`() {
        BerlinerEnsembleSpielplanScraper.eventType("Christiane Paul liest: Marzahn Mon Amour", "Von Katja Oskamp", emptyList()) shouldBe EventType.READING
        BerlinerEnsembleSpielplanScraper.eventType("Friedman im Gespräch: Auschwitz", "Mit Matthias Brandt", listOf("Diskurs")) shouldBe EventType.READING
        BerlinerEnsembleSpielplanScraper.eventType("Volkseigenton", "Konzert mit Ragna Schirmer", emptyList()) shouldBe EventType.CONCERT
        BerlinerEnsembleSpielplanScraper.eventType("Drei Schwestern", "Von Anton Tschechow", listOf("Theatertag")) shouldBe EventType.SHOW
    }
}
