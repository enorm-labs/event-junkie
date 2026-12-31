package de.norm.events.scraper.bricks

import de.norm.events.event.ArtistRole
import de.norm.events.event.EventType
import de.norm.events.scraper.ScrapedArtist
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
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

class BricksOverviewPageScraperTest {
    private val baseUrl = "https://www.bricks-berlin.club/events-guestlist"

    /** The day the fixture was saved: the Thursday 31.12. is this year, the Friday 01.01. next year. */
    private val clock: Clock = Clock.fixed(Instant.parse("2026-12-30T12:00:00Z"), ZoneId.of("Europe/Berlin"))

    private val events: List<ScrapedEvent> by lazy {
        BricksOverviewPageScraper(clock).scrape(fixtureDocument("bricks/bricks-overview.html", baseUrl), baseUrl)
    }

    @Test
    fun `reads every public night and skips the private hire`() {
        events shouldHaveSize 8
        events.map { it.eventDate.toString() } shouldContainExactly
            listOf("2026-12-31", "2027-01-01", "2027-01-02", "2027-01-08", "2027-01-09", "2027-01-16", "2027-01-22", "2027-01-23")
        events.none { it.title.contains("CLOSED", ignoreCase = true) } shouldBe true
    }

    @Test
    fun `maps a fully populated night`() {
        val nye = events.first()
        nye.title shouldBe "NEW YEAR’S EVE – RED AFFAIR"
        nye.eventType shouldBe EventType.PARTY.name
        nye.eventDate shouldBe LocalDate.of(2026, 12, 31)
        nye.startTime shouldBe LocalTime.of(22, 0)
        nye.ticketUrl shouldBe "https://vip.bricks-berlin.club/nye2026#tickets"
        nye.imageUrl!! shouldStartWith "https://images.squarespace-cdn.com/"
        nye.description!! shouldStartWith "Silvester im BRICKS: Red Affair."
        nye.description.split("\n\n") shouldHaveSize 2
        nye.sourceUrl shouldBe baseUrl
        nye.sourceId shouldBe "bricks:2026-12-31-new-year-s-eve-red-affair"
    }

    @Test
    fun `a guest-list night has no ticket link and starts at eleven`() {
        val friday = events.first { it.eventDate == LocalDate.of(2027, 1, 1) }
        friday.title shouldBe "FIRST GIVEN FRIDAY"
        friday.startTime shouldBe LocalTime.of(23, 0)
        friday.ticketUrl.shouldBeNull()
        friday.promoters.shouldBeEmpty()
    }

    @Test
    fun `an x title credits both crews`() {
        events.first { it.title == "LDO WORLD x SOLUTION" }.promoters shouldContainExactly listOf("LDO WORLD", "SOLUTION")
    }

    @Test
    fun `a section without a date line is not a night`() {
        val html =
            """
            <section data-section-id="a"><div class="sqs-html-content"><h3>Deine eigene Veranstaltung?</h3><p>Text</p></div></section>
            <section data-section-id="b"><div class="sqs-html-content"><p><strong>SAMSTAG</strong><br>09.01. 11:30pm</p></div>
              <div class="sqs-html-content"><h3><strong>I LOVE HIP HOP</strong></h3></div></section>
            """.trimIndent()
        val parsed = BricksOverviewPageScraper(clock).scrape(Jsoup.parse(html, baseUrl), baseUrl)
        parsed shouldHaveSize 1
        parsed.single().startTime shouldBe LocalTime.of(23, 30)
        parsed.single().description.shouldBeNull()
    }

    @Test
    fun `bills the DJs the running text names (events 22480 and 22484)`() {
        fun djs(title: String) = events.first { it.title == title }.artists

        djs("NEW YEAR’S EVE – RED AFFAIR") shouldContainExactly listOf("REL", "CHOPPA", "SAMZZ").map { ScrapedArtist(it, ArtistRole.DJ) }
        djs("I LOVE HIP HOP") shouldContainExactly listOf("DJ Mercico", "DJ Luvtime").map { ScrapedArtist(it, ArtistRole.DJ) }
    }

    @Test
    fun `a list of styles in capitals bills nobody`() {
        val html =
            """
            <section data-section-id="b"><div class="sqs-html-content"><p><strong>SAMSTAG</strong><br>09.01. 11:30pm</p></div>
              <div class="sqs-html-content"><h3><strong>URBAN NIGHT</strong></h3><p>Die Nacht mit TRAP, DANCEHALL und AFROBEATS.</p></div></section>
            """.trimIndent()

        BricksOverviewPageScraper(clock)
            .scrape(Jsoup.parse(html, baseUrl), baseUrl)
            .single()
            .artists
            .shouldBeEmpty()
    }
}
