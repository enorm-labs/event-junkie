package de.norm.events.scraper.renate

import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/** The end of a Renate party of several days (#7868), from the New Year row as the homepage printed it. */
class RenateOverviewPageScraperEndTest {
    private val clock: Clock = Clock.fixed(Instant.parse("2026-12-30T10:00:00Z"), ZoneId.of("Europe/Berlin"))
    private val scraper = RenateOverviewPageScraper(clock)
    private val baseUrl = "https://www.renate.cc/"

    private fun newYear(edit: (String) -> String = { it }): ScrapedEvent {
        val html = fixtureDocument("renate/renate-nye-2026.html", baseUrl).outerHtml()
        return scraper.scrape(Jsoup.parse(edit(html), baseUrl), baseUrl).single()
    }

    @Test
    fun `ends on the day its END heading names, at the time the length in the title gives`() {
        val event = newYear()
        event.eventDate shouldBe LocalDate.of(2026, 12, 31)
        event.startTime shouldBe LocalTime.of(22, 0)
        event.endDate shouldBe LocalDate.of(2027, 1, 3)
        event.endTime shouldBe LocalTime.of(10, 0)
    }

    @Test
    fun `keeps the heading's day and no time when the length ends on another day`() {
        val event = newYear { it.replace(": 60h w/", ": 40h w/") }
        event.endDate shouldBe LocalDate.of(2027, 1, 3)
        event.endTime.shouldBeNull()
    }

    @Test
    fun `takes the day and the time from the length when no heading closes with END`() {
        val event = newYear { it.replace("SUN 03.01 END", "SUN 03.01") }
        event.endDate shouldBe LocalDate.of(2027, 1, 3)
        event.endTime shouldBe LocalTime.of(10, 0)
    }

    @Test
    fun `takes the day from the heading when the title prints no length`() {
        val event = newYear { it.replace(": 60h w/", " w/") }
        event.endDate shouldBe LocalDate.of(2027, 1, 3)
        event.endTime.shouldBeNull()
    }

    @Test
    fun `stores no end without an END heading and a length`() {
        val event = newYear { it.replace(": 60h w/", " w/").replace("SUN 03.01 END", "SUN 03.01") }
        event.endDate.shouldBeNull()
        event.endTime.shouldBeNull()

        val november = Clock.fixed(Instant.parse("2026-11-10T10:00:00Z"), ZoneId.of("Europe/Berlin"))
        RenateOverviewPageScraper(november)
            .scrape(fixtureDocument("renate/renate-overview-2026-11-10.html", baseUrl), baseUrl)
            .filter { it.endDate != null || it.endTime != null }
            .shouldBeEmpty()
    }
}
