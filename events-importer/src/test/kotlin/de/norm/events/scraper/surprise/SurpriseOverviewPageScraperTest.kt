package de.norm.events.scraper.surprise

import de.norm.events.event.ArtistRole
import de.norm.events.scraper.AcceptedLimitations
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldStartWith
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalTime

/** Unit tests for [SurpriseOverviewPageScraper], against a saved copy of the real events page. */
class SurpriseOverviewPageScraperTest {
    private val scraper = SurpriseOverviewPageScraper()
    private val baseUrl = "https://surprise-berlin.de/events-programs.php"

    private val events: List<ScrapedEvent> by lazy { scraper.scrape(fixtureDocument("surprise/surprise-overview.html", baseUrl), baseUrl) }

    private fun night(date: String) = events.single { it.eventDate == LocalDate.parse(date) }

    @Test
    fun `scrape reads every night on the page`() {
        events.map { it.eventDate } shouldContainExactly
            listOf("2026-12-24", "2026-12-25", "2026-12-26", "2026-12-31").map(LocalDate::parse)
    }

    @Test
    fun `scrape reads one night in full`() {
        val night = night("2026-12-26")

        night.title shouldBe "We Love Afrobeats"
        night.eventType shouldBe "PARTY"
        night.doorsTime shouldBe LocalTime.of(22, 0)
        night.startTime.shouldBeNull()
        night.endDate shouldBe LocalDate.parse("2026-12-27")
        night.endTime shouldBe LocalTime.of(7, 0)
        night.sourceUrl shouldBe "$baseUrl?event=we-love-afrobeats-berlin-2026-12-26"
        night.sourceId shouldBe "surprise:2026-12-26"
        night.imageUrl!! shouldStartWith "https://surprise-berlin.de/images/events/"
        night.genre.shouldBeNull()
        night.ticketUrl.shouldBeNull()
        night.description!! shouldStartWith "Make the most of the festive weekend"
        night.artists.map { it.name } shouldContainExactly listOf("DJ Rolex", "DJ Judex")
        night.artists.map { it.role }.distinct() shouldContainExactly listOf(ArtistRole.DJ)
    }

    @Test
    fun `every night takes the house genre`() {
        AcceptedLimitations.withHouseGenre(EventSource.SURPRISE, events).map { it.genre }.distinct() shouldBe
            listOf("Afrobeats, Amapiano, Hip Hop, R&B, Dancehall")
    }

    @Test
    fun `the title keeps the name before the dash, without the city`() {
        events.map { it.title } shouldContainExactly
            listOf("Christmas Eve Party", "Christmas Day Party", "We Love Afrobeats", "New Year’s Eve Party")
    }

    @Test
    fun `the lowest entry price is the box-office price and the entry line goes in the note`() {
        val night = night("2026-12-26")

        night.priceBoxOffice shouldBe BigDecimal("15")
        night.pricePresale.shouldBeNull()
        night.priceNote shouldBe "Ladies €15 (includes €5 for drinks) · Men €25 (includes €10 for drinks)"
        night("2026-12-31").priceBoxOffice shouldBe BigDecimal("25")
    }

    @Test
    fun `a guest DJ placeholder is no act`() {
        night("2026-12-24").artists.map { it.name } shouldContainExactly listOf("DJ Twoby")
    }

    @Test
    fun `a ticket link becomes the ticket URL, and the table reservation does not`() {
        night("2026-12-31").ticketUrl!! shouldStartWith "https://www.eventbrite.de/e/new-years-party-tickets-"
        night("2026-12-25").ticketUrl.shouldBeNull()
    }

    @Test
    fun `a night without a date is skipped`() {
        val html =
            """
            <article class="program-card">
              <div class="program-copy">
                <time>Saturday, 26 December 2026</time>
                <h3 class="program-event-title">Party</h3>
              </div>
            </article>
            """.trimIndent()

        scraper.scrape(Jsoup.parse(html, baseUrl), baseUrl).shouldBeEmpty()
    }

    @Test
    fun `a night without opening hours has doors but no end`() {
        val html =
            """
            <article class="program-card">
              <div class="program-copy">
                <time datetime="2027-01-02T23:00:00+01:00">Saturday, 2 January 2027</time>
                <h3 class="program-event-title">We Love Afrobeats – Saturday Party Berlin, 2 January 2027</h3>
              </div>
            </article>
            """.trimIndent()

        val night = scraper.scrape(Jsoup.parse(html, baseUrl), baseUrl).single()

        night.title shouldBe "We Love Afrobeats"
        night.doorsTime shouldBe LocalTime.of(23, 0)
        night.endTime.shouldBeNull()
        night.sourceUrl shouldBe baseUrl
        night.artists shouldHaveSize 0
    }
}
