package de.norm.events.scraper.ballhausost

import de.norm.events.common.BERLIN
import de.norm.events.event.EventType
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime

class BallhausOstProgrammScraperTest {
    private val clock = Clock.fixed(ZonedDateTime.of(2026, 12, 22, 12, 0, 0, 0, BERLIN).toInstant(), BERLIN)
    private val events = BallhausOstProgrammScraper(clock).scrape(fixtureDocument("ballhausost/ballhaus-ost-home.html", "https://www.ballhausost.de/"))

    @Test
    fun `reads every performance once and skips the advice session`() {
        events.size shouldBe 16
        events.map { it.sourceId }.toSet().size shouldBe 16
        events.none { it.title.startsWith("Kooperieren") } shouldBe true
        events.first().eventDate shouldBe LocalDate.of(2027, 1, 16)
        events.last().eventDate shouldBe LocalDate.of(2027, 2, 21)
    }

    @Test
    fun `reads a premiere with its company`() {
        val premiere = events.first { it.title == "Elektrik" }

        premiere.eventDate shouldBe LocalDate.of(2027, 1, 22)
        premiere.startTime shouldBe LocalTime.of(20, 0)
        premiere.subtitle shouldBe "La Cage"
        premiere.eventType shouldBe EventType.SHOW.name
        premiere.sourceUrl shouldBe "https://www.ballhausost.de/produktion/elektrik/"
        premiere.sourceId shouldBe "ballhaus_ost:elektrik-2027-01-22-2000"
        premiere.artists.shouldBeEmpty()
    }

    @Test
    fun `bills the artist of a concert`() {
        val concert = events.first { it.title == "Release Konzert – Jonathan Binhack" }

        concert.eventType shouldBe EventType.CONCERT.name
        concert.artists shouldContainExactly listOf(ScrapedArtist(name = "Jonathan Binhack"))
    }

    @Test
    fun `keeps two performances of one day apart`() {
        events.filter { it.title.startsWith("IT`S A MATCH") && it.eventDate == LocalDate.of(2027, 2, 6) }.map { it.startTime } shouldBe
            listOf(LocalTime.of(18, 0), LocalTime.of(20, 0))
    }
}
