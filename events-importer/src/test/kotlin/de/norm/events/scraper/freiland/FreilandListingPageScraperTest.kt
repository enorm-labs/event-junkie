package de.norm.events.scraper.freiland

import de.norm.events.event.EventType
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldStartWith
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset

/** Unit tests for [FreilandListingPageScraper], against the saved `/de/events` page. */
class FreilandListingPageScraperTest {
    private val clock: Clock = Clock.fixed(Instant.parse("2026-12-13T12:00:00Z"), ZoneOffset.UTC)
    private val events = FreilandListingPageScraper(clock).scrape(fixtureDocument("freiland/freiland-events.html", LISTING), LISTING)

    @Test
    fun `the stage dates of the 98 are kept`() {
        events shouldHaveSize 40
        events.count { it.title == "DJ Lounge" } shouldBe 24
        events.count { it.title == "Non Grata vol. 28" } shouldBe 6
    }

    @Test
    fun `a party date is read in full`() {
        val event = events.single { it.sourceId == "freiland:19792" }

        event.title shouldBe "Non Grata vol. 28"
        event.eventType shouldBe EventType.PARTY.name
        event.eventDate shouldBe LocalDate.of(2026, 12, 17)
        event.startTime shouldBe LocalTime.of(19, 0)
        event.endDate shouldBe LocalDate.of(2026, 12, 17)
        event.endTime shouldBe LocalTime.of(23, 30)
        event.room shouldBe "hausZwei"
        event.sourceUrl shouldBe "https://www.freiland-potsdam.de/de/event/195/non-grata-vol-28/2026-12-17"
        val description = event.description.shouldNotBeNull()
        description shouldStartWith "NON GRATA vol.28 @hausZwei"
        description shouldContain "Line-Up"
    }

    @Test
    fun `counselling, workshops, bar nights and the soli dinner are dropped`() {
        listOf(
            "Beratung zur Wehrpflicht",
            "TouchDesigner Workshop mit Elisa Visca",
            "CCC-Streaming im hausZwei",
            "Swingtresen",
            "Gaming Tresen",
            "RasthausZwei"
        ).forEach { title -> events.none { it.title == title } shouldBe true }
    }

    @Test
    fun `a date years ahead is a typo and is skipped`() {
        events.none { it.title == "NON GRATA Clubnacht" } shouldBe true
    }

    @Test
    fun `the categories type the date`() {
        events.single { it.title.startsWith("„Richter") }.eventType shouldBe EventType.SHOW.name
        events.single { it.title == "Potshow im Januar" }.eventType shouldBe EventType.READING.name
        events.single { it.title == "Balfolk-Tanzabend" }.eventType shouldBe EventType.CONCERT.name
        events.first { it.title == "DJ Lounge" }.eventType shouldBe EventType.PARTY.name
        events.single { it.title == "Take Off" }.eventType shouldBe EventType.PARTY.name
    }

    @Test
    fun `the text's doors time, ticket link and free entry are read`() {
        val potshow = events.single { it.title == "Potshow im Januar" }
        potshow.doorsTime shouldBe LocalTime.of(19, 0)
        potshow.startTime shouldBe LocalTime.of(20, 0)
        potshow.ticketUrl shouldBe "https://tixforgigs.shop/de/events/78837"
        events.single { it.title.startsWith("„Richter") }.ticketUrl shouldBe
            "https://www.eventim-light.com/de/a/673b53cce0db067b95620456/e/6afb59bbeb88553b0f8612f5"
        events.filter { it.ticketUrl != null }.map { it.title }.toSet() shouldBe
            setOf("Potshow im Januar", events.single { it.title.startsWith("„Richter") }.title)

        val lounge = events.first { it.title == "DJ Lounge" }
        lounge.free shouldBe true
        lounge.room.shouldBeNull()
    }

    @Test
    fun `the CMS's 23 59 is no end`() {
        val event = events.single { it.title == "Take Off" }

        event.endTime.shouldBeNull()
        event.endDate.shouldBeNull()
    }

    @Test
    fun `a page without the payload has no dates`() {
        FreilandListingPageScraper(clock).scrape(Jsoup.parse("<div id=app></div>", LISTING), LISTING) shouldHaveSize 0
    }

    @Test
    fun `an uncategorised row is kept and a stage category beside counselling is not`() {
        inScope(emptySet()) shouldBe true
        inScope(setOf("konzert", "soli")) shouldBe true
        inScope(setOf("musik", "workshop")) shouldBe false
        inScope(setOf("tresen")) shouldBe false
    }

    private companion object {
        const val LISTING = "https://www.freiland-potsdam.de/de/events"
    }
}
