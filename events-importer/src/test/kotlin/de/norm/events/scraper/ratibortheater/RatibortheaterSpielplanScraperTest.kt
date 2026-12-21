package de.norm.events.scraper.ratibortheater

import de.norm.events.event.EventType
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldContainAll
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotContain
import io.kotest.matchers.string.shouldStartWith
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.LocalTime

class RatibortheaterSpielplanScraperTest {
    private val baseUrl = "https://www.ratibortheater.de/spielplan"
    private val events = RatibortheaterSpielplanScraper().scrape(fixtureDocument("ratibortheater/ratibortheater-spielplan.html", baseUrl), baseUrl)

    @Test
    fun `reads every public performance with its own id`() {
        events shouldHaveSize 86
        events.map { it.sourceId }.toSet() shouldHaveSize 86
        events.map { it.eventType }.toSet() shouldBe setOf(EventType.COMEDY.name)
    }

    @Test
    fun `reads a performance with its date, time, text, show page and shop`() {
        val show = events.first { it.title == "Ick & Berlin" && it.eventDate == LocalDate.of(2026, 12, 30) }

        show.startTime shouldBe LocalTime.of(20, 0)
        show.sourceUrl shouldBe "https://www.ratibortheater.de/shows/ick-und-berlin"
        show.sourceId shouldBe "ratibortheater:ick-und-berlin-2026-12-30-2000"
        show.ticketUrl shouldBe "https://gorillas.billeto.net/basket/event/1/122228940?lang=de"
        show.soldOut shouldBe false
        show.description.shouldNotBeNull() shouldStartWith "An diesem Abend dreht sich alles"
        show.description.shouldNotBeNull() shouldNotContain "Mehr über diese Show"
    }

    @Test
    fun `keeps two performances on one day apart, and reads a sold-out one`() {
        val silvester = events.filter { it.title == "Silvester mit den Gorillas" }.sortedBy { it.startTime }

        silvester.map { it.startTime } shouldBe listOf(LocalTime.of(16, 0), LocalTime.of(20, 0))
        silvester.first().soldOut shouldBe true
        silvester.first().sourceUrl shouldBe baseUrl
        silvester.map { it.sourceId }.toSet() shouldHaveSize 2
    }

    @Test
    fun `splits a subtitle from the title, unless the break cuts the title`() {
        events.first { it.title == "Bring Dein Ding" }.subtitle shouldBe "Geschenkespecial"
        events.map { it.title } shouldContainAll
            listOf(
                "30 Jahre - 30 Events: Ein Anfang und zwei Enden",
                "30 Jahre - 30 Events: Bring Dein Ding",
                "30 years - 30 events: Gorillas & international friends"
            )
    }

    @Test
    fun `leaves out the shows for school groups`() {
        events.filter { it.subtitle.orEmpty().contains("Schulgruppen") || it.title.contains("Schulgruppen") } shouldHaveSize 0
    }
}
