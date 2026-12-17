package de.norm.events.scraper.meinfreundharvey

import de.norm.events.event.EventType
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.time.DayOfWeek
import java.time.LocalTime

class MeinFreundHarveyProgrammPageScraperTest {
    private val scraper = MeinFreundHarveyProgrammPageScraper()
    private val baseUrl = "https://www.meinfreundharvey.com/programm/"
    private val shows = scraper.scrape(fixtureDocument("meinfreundharvey/meinfreundharvey-programm.html", baseUrl), baseUrl)

    @Test
    fun `reads every weekly show with its weekday, two on Friday`() {
        shows.map { it.dayOfWeek to it.title } shouldContainExactly
            listOf(
                DayOfWeek.WEDNESDAY to "THE STANDUP SPEAKEASY",
                DayOfWeek.THURSDAY to "LIVE JAZZ PIANO",
                DayOfWeek.FRIDAY to "PIMP MY JOKES COMEDY",
                DayOfWeek.FRIDAY to "COMEDY NEAT",
                DayOfWeek.SATURDAY to "TOP SHELF COMEDY"
            )
    }

    @Test
    fun `a comedy show carries its 24-hour times, its host without the handle, and its ticket shop`() {
        val wednesday = shows.first()
        wednesday.startTime shouldBe LocalTime.of(20, 0)
        wednesday.endTime shouldBe LocalTime.of(21, 30)
        wednesday.subtitle shouldBe "English Stand-up Comedy"
        wednesday.host shouldBe "Steph DePrez"
        wednesday.eventType shouldBe EventType.COMEDY
        wednesday.genre.shouldBeNull()
        wednesday.free shouldBe false
        wednesday.ticketUrl shouldBe
            "https://www.eventbrite.de/e/the-standup-speakeasy-english-comedy-with-fine-whiskey-and-cocktails-tickets-2005074335312"
        shows.first { it.title == "COMEDY NEAT" }.startTime shouldBe LocalTime.of(21, 0)
    }

    @Test
    fun `the jazz night is a free concert with no host and no ticket link`() {
        val jazz = shows.single { it.dayOfWeek == DayOfWeek.THURSDAY }
        jazz.eventType shouldBe EventType.CONCERT
        jazz.genre shouldBe "Jazz"
        jazz.free shouldBe true
        jazz.host.shouldBeNull()
        jazz.ticketUrl.shouldBeNull()
        jazz.endTime shouldBe LocalTime.of(22, 0)
    }

    @Test
    fun `a slot without times and a heading that names no weekday are skipped`() {
        val html =
            """
            <section class="day"><h2>specials · sonderabende</h2><div class="slot"><p>20–22 Uhr</p><h3>A</h3></div></section>
            <section class="day"><h2>mondays · montags</h2><div class="slot"><p>soon</p><h3>B</h3></div></section>
            """.trimIndent()
        scraper.scrape(Jsoup.parse(html, baseUrl), baseUrl).shouldBeEmpty()
    }
}
