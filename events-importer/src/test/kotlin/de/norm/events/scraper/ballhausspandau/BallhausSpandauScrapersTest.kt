package de.norm.events.scraper.ballhausspandau

import de.norm.events.event.ArtistRole
import de.norm.events.event.EventType
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.fixtureDocument
import de.norm.events.scraper.fixtureText
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.kotest.matchers.string.shouldStartWith
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalTime

class BallhausSpandauScrapersTest {
    private val baseUrl = "https://ballhaus-spandau.club/events/"

    private val listing: List<ScrapedEvent> by lazy {
        BallhausSpandauListingScraper().scrape(Jsoup.parseBodyFragment(fixtureText("ballhausspandau/ballhaus-spandau-listing.html"), baseUrl), baseUrl)
    }

    private fun enrich(
        slug: String,
        fixture: String
    ): ScrapedEvent? {
        val row = listing.first { it.sourceId == "ballhaus_spandau:$slug" }
        return BallhausSpandauEventPageScraper().enrich(row, fixtureDocument("ballhausspandau/$fixture", row.sourceUrl))
    }

    @Test
    fun `reads every night of the listing and skips the closed dates`() {
        listing shouldHaveSize 12
        listing.none { it.title.contains("geschlossen", ignoreCase = true) } shouldBe true
        listing.first().eventDate shouldBe LocalDate.of(2026, 12, 31)
        listing.last().eventDate shouldBe LocalDate.of(2027, 2, 19)
    }

    @Test
    fun `maps a listing row with its times running past midnight`() {
        val row = listing.first { it.title == "80er Party" && it.eventDate == LocalDate.of(2027, 1, 9) }
        row.eventType shouldBe EventType.PARTY.name
        row.startTime shouldBe LocalTime.of(22, 0)
        row.endDate shouldBe LocalDate.of(2027, 1, 10)
        row.endTime shouldBe LocalTime.of(5, 0)
        row.sourceUrl shouldBe "https://ballhaus-spandau.club/tc-events/80er-party-09-01-2027/"
        row.sourceId shouldBe "ballhaus_spandau:80er-party-09-01-2027"
        row.imageUrl!! shouldStartWith "https://ballhaus-spandau.club/wp-content/uploads/"
    }

    @Test
    fun `an event page adds the text, the price and the ticket link, and leaves the facts block out of the text`() {
        val event = enrich("80er-party-09-01-2027", "ballhaus-spandau-event-80er-party.html")!!
        event.description!! shouldStartWith "Mit den Kulthits der 80iger!"
        event.description shouldNotContain "Einlass"
        event.description shouldNotContain "Tickets sind"
        event.priceBoxOffice shouldBe BigDecimal("10.00")
        event.ticketUrl shouldBe "https://tickets.ballhaus-spandau.club/tc-events/80er-party-09-01-2027/"
        event.artists.shouldBeEmpty()
        event.genre.shouldBeNull()
        event.eventDate shouldBe LocalDate.of(2027, 1, 9)
    }

    @Test
    fun `a page with a line-up and a music line bills the DJ and the styles`() {
        val event = enrich("silvester-party-2026-27", "ballhaus-spandau-event-silvester.html")!!
        event.artists shouldContainExactly listOf(ScrapedArtist("DJ Reemon", ArtistRole.DJ))
        event.genre!! shouldBe "Charts, 80TH, 90TH, Black, House, RnB, Classics, All Time Favorites"
        event.priceBoxOffice shouldBe BigDecimal("25.00")
        event.description!! shouldNotContain "KI generiert"
    }

    @Test
    fun `the date line of a page is not read as a fact the listing already holds`() {
        val event = enrich("dancing-queens", "ballhaus-spandau-event-dancing-queens.html")!!
        event.startTime shouldBe LocalTime.of(21, 0)
        event.description!! shouldContain "Sing it. Dance it. Own it."
        event.description shouldNotContain "Datum:"
        event.priceBoxOffice shouldBe BigDecimal("10.00")
    }

    @Test
    fun `a page headed by an h3 with a spaced line-up label is read too`() {
        val event = enrich("90er-party-29-01-2027", "ballhaus-spandau-event-90er-party.html")!!
        event.description shouldBe "Mit den besten Hits dieser Epoche & Live Video-Mixing ins Wochenende!"
        event.artists shouldContainExactly listOf(ScrapedArtist("DJ Chris Energy", ArtistRole.DJ))
        event.priceBoxOffice shouldBe BigDecimal("10.00")
        event.ticketUrl shouldBe "https://tickets.ballhaus-spandau.club/tc-events/90er-party-29-01-2027/"
    }

    @Test
    fun `a page without the content block yields nothing`() {
        BallhausSpandauEventPageScraper().enrich(listing.first(), Jsoup.parse("<main><p>Seite nicht gefunden</p></main>")).shouldBeNull()
    }
}
