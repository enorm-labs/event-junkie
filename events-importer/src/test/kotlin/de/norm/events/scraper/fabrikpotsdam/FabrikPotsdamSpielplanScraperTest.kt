package de.norm.events.scraper.fabrikpotsdam

import de.norm.events.event.EventFeature
import de.norm.events.event.EventType
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.LocalTime

class FabrikPotsdamSpielplanScraperTest {
    private val baseUrl = "https://www.fabrikpotsdam.de/spielplan"
    private val events by lazy {
        FabrikPotsdamSpielplanScraper().scrape(fixtureDocument("fabrikpotsdam/fabrikpotsdam-spielplan.html", baseUrl), baseUrl)
    }

    private fun event(id: String) = events.single { it.sourceId == "fabrik_potsdam:$id" }

    @Test
    fun `parses every date but the practice sessions and the Waschhaus's gallery`() {
        events shouldHaveSize 6
        events.map { it.title } shouldNotContain "Swingtee"
        events.map { it.title } shouldNotContain "Tango Café"
        events.mapNotNull { it.room } shouldNotContain "Kunstraum Potsdam"
        events.map { it.sourceId }.distinct() shouldHaveSize events.size
    }

    @Test
    fun `parses a dance piece for children with its room, end and company`() {
        val piece = event("1838-20261220-1100")

        piece.title shouldBe "The Language of Stone (3+)"
        piece.subtitle shouldBe "Michelle Moura (Berlin)"
        piece.eventType shouldBe EventType.SHOW.name
        piece.eventDate shouldBe LocalDate.of(2026, 12, 20)
        piece.startTime shouldBe LocalTime.of(11, 0)
        piece.endDate shouldBe LocalDate.of(2026, 12, 20)
        piece.endTime shouldBe LocalTime.of(11, 30)
        piece.room shouldBe "fabrik big stage"
        piece.sourceUrl shouldBe "https://www.fabrikpotsdam.de/event/1838"
        piece.ticketUrl shouldBe "https://fabrikpotsdam-gutscheine.reservix.de"
        piece.features.map { it.feature to it.phrase } shouldContainExactly listOf(EventFeature.FOR_CHILDREN to "(3+)")
        piece.artists.shouldBeEmpty()
    }

    @Test
    fun `reads the subtitle of a row without a subline, and leaves the type to the event page`() {
        val reception = event("1893-20270107-1800")

        reception.subtitle shouldBe "New Year's reception between dance, music and new perspectives · Festival prologue"
        reception.eventType.shouldBeNull()
        reception.room.shouldBeNull()
    }

    @Test
    fun `types an exhibition day and reads its free admission`() {
        val day = event("1900-20270109-1600")

        day.eventType shouldBe EventType.EXHIBITION.name
        day.room shouldBe "fabrikcafé"
        day.free shouldBe true
    }

    @Test
    fun `places a room that is not the house's elsewhere, and a cooking evening out of scope`() {
        isElsewhere("Französische Kirche Potsdam") shouldBe true
        isElsewhere("Waschhaus Arena") shouldBe true
        isElsewhere("fabrikcafé") shouldBe false
        isElsewhere("fabrik big stage") shouldBe false
        isOutOfScope(event("1838-20261220-1100").copy(title = "The Belly Connecting Us: Cooking & Memories")) shouldBe true
    }
}
