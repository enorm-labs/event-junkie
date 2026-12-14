package de.norm.events.scraper.twerk

import de.norm.events.common.BERLIN
import de.norm.events.event.EventFeature
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime

class TWerkProgrammScraperTest {
    private val clock = Clock.fixed(Instant.parse("2026-12-14T12:00:00Z"), BERLIN)
    private val events by lazy {
        TWerkProgrammScraper(clock).scrape(fixtureDocument("twerk/twerk-programm.html", "https://www.t-werk.de/"))
    }

    private fun event(id: String) = events.single { it.sourceId == "t_werk:$id" }

    @Test
    fun `parses every date but the dance workshop`() {
        events shouldHaveSize 53
        events.map { it.title } shouldNotContain "Ecstatic Dance Potsdam"
        events.map { it.sourceId }.distinct() shouldHaveSize events.size
    }

    @Test
    fun `sets the year from the weekday, across the turn of the year`() {
        event("weihnachten-beim-kleinen-hasen-20261221-1000").eventDate shouldBe LocalDate.of(2026, 12, 21)
        event("murmels-reise-20270130-1600").eventDate shouldBe LocalDate.of(2027, 1, 30)
    }

    @Test
    fun `parses a children's piece with its company, age and ticket`() {
        val piece = event("murmels-reise-20270130-1600")

        piece.title shouldBe "Murmels Reise (4+)"
        piece.subtitle shouldBe "T-Werk"
        piece.startTime shouldBe LocalTime.of(16, 0)
        piece.sourceUrl shouldBe "https://www.t-werk.de/produktion/murmels-reise"
        piece.ticketUrl shouldBe "https://t-werk.reservix.de/p/reservix/event/2636273"
        piece.soldOut shouldBe false
        piece.features.map { it.feature to it.phrase } shouldContainExactly listOf(EventFeature.FOR_CHILDREN to "(4+)")
    }

    @Test
    fun `gives a second show the date of the row before it, and keeps the note after the clock`() {
        event("wow-20270108-1930").subtitle shouldBe "Waschhaus Varietéprogramm · PREMIERE"
        event("wow-20270109-1930").eventDate shouldBe LocalDate.of(2027, 1, 9)
        event("all-together-now-20270115-1900").eventDate shouldBe LocalDate.of(2027, 1, 15)
    }

    @Test
    fun `marks a sold-out date, which has no ticket link`() {
        val date = event("die-weihnachtsgans-auguste-20261215-1000")

        date.soldOut shouldBe true
        date.ticketUrl.shouldBeNull()
    }
}
