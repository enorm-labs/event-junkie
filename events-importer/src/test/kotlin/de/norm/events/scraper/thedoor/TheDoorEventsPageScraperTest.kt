package de.norm.events.scraper.thedoor

import de.norm.events.event.ArtistRole
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.LocalTime

/** Unit tests for [TheDoorEventsPageScraper], against a saved copy of the real events page. */
class TheDoorEventsPageScraperTest {
    private val scraper = TheDoorEventsPageScraper()
    private val baseUrl = "https://thedoor.club/events/"

    private val events: List<ScrapedEvent> by lazy {
        scraper.scrape(fixtureDocument("thedoor/thedoor-events.html", baseUrl), baseUrl)
    }

    private fun night(date: String) = events.single { it.eventDate == LocalDate.parse(date) }

    private fun djs(date: String) = night(date).artists.map { it.name }

    private fun card(
        title: String,
        lineup: String
    ) = """
        <div class="ct-div-block card-repeater-event"><img src="https://thedoor.club/cover.jpg">
          <div><div><div class="ct-text-block">SA</div><div class="ct-text-block"><span class="ct-span">07.11.2026</span></div>
          <div class="ct-text-block"><span class="ct-span">23:00</span></div></div>
          <h2 class="ct-headline"><span class="ct-span">$title</span></h2>
          <div><div class="ct-text-block">LINEUP:</div><div class="ct-text-block"><span class="ct-span">$lineup</span></div></div></div>
        </div>
        """

    private fun scrapeCard(
        title: String,
        lineup: String
    ) = scraper.scrape(Jsoup.parse(card(title, lineup), baseUrl), baseUrl)

    @Test
    fun `scrape reads every booked night and skips the placeholder Saturday`() {
        events shouldHaveSize 9
        events.map { it.eventDate.dayOfMonth } shouldContainExactly listOf(2, 3, 9, 10, 16, 17, 23, 30, 31)
    }

    @Test
    fun `scrape maps a night with its lineup, time and flyer`() {
        val event = night("2026-10-17")

        event.title shouldBe "Funk You Musik Label Night / Release Party"
        event.eventType shouldBe "PARTY"
        event.startTime shouldBe LocalTime.of(23, 0)
        event.doorsTime.shouldBeNull()
        event.imageUrl shouldBe "https://thedoor.club/wp-content/uploads/2026/10/plastik-funk-17-10-2026.jpg"
        event.sourceUrl shouldBe baseUrl
        event.sourceId shouldBe "the_door:2026-10-17"
        event.artists.map { it.role }.distinct() shouldContainExactly listOf(ArtistRole.DJ)
        djs("2026-10-17") shouldContainExactly listOf("PLASTIK FUNK", "MELENDEZ", "3NERGY", "FRANKIE BALOU")
    }

    @Test
    fun `a single DJ and a crew billing are each one act`() {
        djs("2026-10-02") shouldContainExactly listOf("NICOLAI KUBERA")
        djs("2026-10-30") shouldContainExactly listOf("ABF & Friends")
    }

    @Test
    fun `a weekday title with a real lineup is a night`() {
        val event = scrapeCard("Saturday", "DJ ONE, DJ TWO").single()

        event.title shouldBe "Saturday"
        event.artists.map { it.name } shouldContainExactly listOf("DJ ONE", "DJ TWO")
    }

    @Test
    fun `a named night still waiting for its lineup is kept without artists`() {
        val event = scrapeCard("Pre Halloween", "Coming Soon").single()

        event.title shouldBe "Pre Halloween"
        event.artists.shouldBeEmpty()
    }

    @Test
    fun `a German weekday placeholder with TBA is skipped`() {
        scrapeCard("Freitag", "TBA").shouldBeEmpty()
    }

    // Event 17410: the grid shows Christmas Day as a card titled WE ARE CLOSED, with CLOSED for its time and `-` for its lineup.
    @Test
    fun `a closed day is skipped and the nights beside it are kept`() {
        val nights = scraper.scrape(fixtureDocument("thedoor/thedoor-events-closed-day.html", baseUrl), baseUrl)

        nights.map { it.eventDate.dayOfMonth } shouldContainExactly listOf(11, 12, 18, 19, 26, 31)
        nights.map { it.title } shouldNotContain "WE ARE CLOSED"
    }

    @Test
    fun `a title that only mentions a closure is a night`() {
        scrapeCard("Die Tür bleibt geschlossen – Live", "Lia").map { it.title } shouldContainExactly listOf("Die Tür bleibt geschlossen – Live")
        scrapeCard("Closed Captions", "Lia").map { it.title } shouldContainExactly listOf("Closed Captions")
    }

    // #6246: `Fleur X The Door` bills `Niklas Beuscher X MELENDEZ`, a back-to-back of two DJs.
    @Test
    fun `an upper-case X in a lineup entry bills two DJs back to back and leaves the title whole`() {
        val night = scraper.scrape(fixtureDocument("thedoor/thedoor-events-closed-day.html", baseUrl), baseUrl).single { it.eventDate.dayOfMonth == 12 }

        night.title shouldBe "Fleur X The Door"
        night.artists.map { it.name } shouldContainExactly listOf("Niklas Beuscher", "MELENDEZ")
        night.artists.map { it.b2bWithPrevious } shouldContainExactly listOf(false, true)
        night.artists.map { it.role }.distinct() shouldContainExactly listOf(ArtistRole.DJ)
    }

    @Test
    fun `an X join splits inside a comma list and marks only the DJ after it`() {
        val artists = scrapeCard("Night", "ABF, Lia X Mo, NOVCØ").single().artists

        artists.map { it.name } shouldContainExactly listOf("ABF", "Lia", "Mo", "NOVCØ")
        artists.map { it.b2bWithPrevious } shouldContainExactly listOf(false, false, true, false)
    }

    @Test
    fun `an x inside a word or a lower-case x keeps the name whole`() {
        scrapeCard("Night", "Xenia Alexx, DJ Maxx").single().artists.map { it.name } shouldContainExactly listOf("Xenia Alexx", "DJ Maxx")
        scrapeCard("Night", "Lia x Mo").single().artists.map { it.name } shouldContainExactly listOf("Lia x Mo")
    }

    @Test
    fun `a known duo billed with an X stays one act`() {
        scrapeCard("Night", "Noah X Petter").single().artists.map { it.name } shouldContainExactly listOf("Noah X Petter")
    }

    @Test
    fun `a page without a grid yields nothing`() {
        scraper.scrape(Jsoup.parse("<html><body><p>Closed</p></body></html>", baseUrl), baseUrl).shouldBeEmpty()
    }
}
