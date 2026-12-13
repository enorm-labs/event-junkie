package de.norm.events.scraper.bergwerk

import de.norm.events.event.ArtistRole
import de.norm.events.event.EventFeature
import de.norm.events.event.EventType
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldEndWith
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalTime

class BergwerkMonthPageScraperTest {
    private val scraper = BergwerkMonthPageScraper()
    private val decemberUrl = "https://www.bergwerk-club.de/veranstaltungen/dezember-2026/"
    private val december = scraper.scrape(fixtureDocument("bergwerk/bergwerk-dezember-2026.html", decemberUrl), decemberUrl)

    @Test
    fun `reads every night of the month but the painting evening and the night at another address`() {
        december.map { it.title } shouldContainExactly
            listOf(
                "PopRock Night",
                "Let´s Dance Party",
                "FOREVER CLUB",
                "Kids on the Dancefloor",
                "Engel der Nacht",
                "AfterWork Party",
                "Fired Up!",
                "Night Clubbing",
                "Silvester Gala 2026/27"
            )
    }

    @Test
    fun `reads a club night's date, time, DJ, entry and poster`() {
        val night = december.single { it.title == "PopRock Night" }

        night.eventDate shouldBe LocalDate.of(2026, 12, 4)
        night.startTime shouldBe LocalTime.of(20, 0)
        night.eventType shouldBe EventType.PARTY.name
        night.subtitle shouldBe "mit DJ Desert Fox"
        night.artists shouldContainExactly listOf(ScrapedArtist(name = "DJ Desert Fox", role = ArtistRole.DJ))
        night.priceBoxOffice shouldBe BigDecimal("10")
        night.priceNote shouldBe "bis 21:59 Uhr Eintritt frei, ab 22:00 Uhr 10 €"
        night.free shouldBe false
        night.description!! shouldContain "Pop- und Rockgeschichte"
        night.imageUrl!! shouldContain "width=1920"
        night.imageUrl shouldEndWith ".jpg"
        night.ticketUrl.shouldBeNull()
        night.sourceUrl shouldBe decemberUrl
        night.sourceId shouldBe "bergwerk:2026-12-04-poprock-night"
    }

    @Test
    fun `marks the afternoon children's disco and keeps the shop link of a ticketed night`() {
        val kids = december.single { it.title == "Kids on the Dancefloor" }
        kids.startTime shouldBe LocalTime.of(16, 0)
        kids.features.map { it.feature } shouldContainExactly listOf(EventFeature.FOR_CHILDREN)

        val gala = december.single { it.title == "Silvester Gala 2026/27" }
        gala.artists.shouldBeEmpty()
        gala.priceBoxOffice.shouldBeNull()
        gala.ticketUrl!! shouldContain "eventim-light.com"
    }

    @Test
    fun `gives two nights on one date their own ids`() {
        december.filter { it.eventDate == LocalDate.of(2026, 12, 12) }.map { it.sourceId }.toSet() shouldHaveSize 2
    }

    @Test
    fun `rolls a two-digit year into the next year on the January page`() {
        val januaryUrl = "https://www.bergwerk-club.de/veranstaltungen/januar-2027/"
        val january = scraper.scrape(fixtureDocument("bergwerk/bergwerk-januar-2027.html", januaryUrl), januaryUrl)

        january shouldHaveSize 10
        january.all { it.eventDate.year == 2027 } shouldBe true
        january.single { it.title == "White Party - 4th Birthday Bash" }.priceBoxOffice shouldBe BigDecimal("10")
    }

    @Test
    fun `reads no night from a page without a dated block`() {
        scraper
            .scrape(
                Jsoup.parse("<main data-testid=static-page-main><div data-testid=static-text-element><p>Sommerpause</p></div></main>", decemberUrl),
                decemberUrl
            ).shouldBeEmpty()
    }
}
