package de.norm.events.scraper.thewall

import de.norm.events.scraper.detectFree
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldStartWith
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalTime

class TheWallEventsPageScraperTest {
    private val scraper = TheWallEventsPageScraper()
    private val url = "https://thewallcomedy.com/venues/thewallcomedy/events/"

    private fun scrape(name: String) = scraper.scrape(fixtureDocument("thewall/$name", url), url)

    @Test
    fun `reads the twelve events of the first page`() {
        scrape("thewall-events.html") shouldHaveSize 12
    }

    @Test
    fun `maps a showcase from its JSON-LD`() {
        val show = scrape("thewall-events.html").first { it.title == "On Fire ! Scorching Stand Up Comedy!" }

        show.eventType shouldBe "COMEDY"
        show.eventDate shouldBe LocalDate.of(2026, 10, 8)
        show.startTime shouldBe LocalTime.of(20, 0)
        show.endDate shouldBe LocalDate.of(2026, 10, 8)
        show.endTime shouldBe LocalTime.of(22, 0)
        show.sourceUrl shouldBe "https://thewallcomedy.com/events/2026-10-08-the-wall-comedy-on-fire-scorching-stand-up-comedy/"
        show.sourceId shouldBe "the_wall:2026-10-08-the-wall-comedy-on-fire-scorching-stand-up-comedy"
        show.imageUrl.shouldNotBeNull() shouldStartWith "https://spotagig.eu/media/"
        show.description.shouldNotBeNull() shouldStartWith "On Fire!"
        show.status shouldBe "SCHEDULED"
    }

    @Test
    fun `moves an image the platform names on localhost back to spotagig eu`() {
        val html =
            """
            <script type="application/ld+json">
            {"@context": "https://schema.org", "@type": "Event", "name": "Open Mic",
             "url": "https://spotagig.eu/events/2026-10-14-open-mic/", "startDate": "2026-10-14T20:00:00+00:00",
             "image": "https://localhost/media/user_3ad6d03b/1790690908.227793/event_image.jpg"}
            </script>
            """.trimIndent()

        scraper.scrape(Jsoup.parse(html, url), url).single().imageUrl shouldBe
            "https://spotagig.eu/media/user_3ad6d03b/1790690908.227793/event_image.jpg"
    }

    @Test
    fun `reads the Eventbrite ticket page and its price from the offers (event 17749)`() {
        val show = scraper.scrape(Jsoup.parse(offerEvent(15), url), url).single()

        show.ticketUrl shouldBe "https://www.eventbrite.com/e/2006495305472"
        show.pricePresale shouldBe BigDecimal(15)
        show.free shouldBe false
    }

    @Test
    fun `reads a 0 EUR offer as a reservation, with no price and not free (event 17748)`() {
        val show = scraper.scrape(Jsoup.parse(offerEvent(0), url), url).single()

        show.ticketUrl shouldBe "https://www.eventbrite.com/e/2006495305472"
        show.pricePresale shouldBe null
        show.free shouldBe false
    }

    @ParameterizedTest
    @CsvSource(
        delimiter = '|',
        textBlock = """
        Space is limited! You pay for the show after the event, we recommend 12-15 EUR                         | We recommend 12-15 EUR
        Recommended donation 7-10€ cash/card Entry is free so you can leave if nothing's making you happy.      | Recommended donation 7-10€
        It's Pay What You Want. Free Entry + Donation based. We suggest a donation of 10€-20€. Students 5€-7€. | We suggest a donation of 10€-20€
        to keep this world a drama free place we suggest a contribution of €12 for students and €15 for all!  | We suggest a contribution of €12 for students and €15
        Der Eintritt zur Show ist frei, wir freuen uns am Ende über eine Spende.                               |"""
    )
    fun `reads the amount a show paid after it suggests as the price note (event 17748)`(
        text: String,
        note: String?
    ) {
        val show = scraper.scrape(Jsoup.parse(offerEvent(0, text), url), url).single()

        show.priceNote shouldBe note
        detectFree(show.pricePresale, priceNote = show.priceNote) shouldBe false
    }

    @Test
    fun `keeps a 2 EUR reservation as the presale and its suggested contribution as the note (#6686)`() {
        val text = "Reserve your seat for just €2, and at the end of the show you decide what it was worth (suggested contribution: €10-15)."
        val show = scraper.scrape(Jsoup.parse(offerEvent(2, text), url), url).single()

        show.pricePresale shouldBe BigDecimal(2)
        show.priceNote shouldBe "Suggested contribution: €10-15"
        show.free shouldBe false
    }

    @Test
    fun `reads the doors and the show time of the text over the JSON-LD clock (#6686)`() {
        val show = scrape("thewall-events.html").first { it.title.startsWith("Saying the Wrong Thing") }

        show.doorsTime shouldBe LocalTime.of(19, 30)
        show.startTime shouldBe LocalTime.of(20, 30)
        show.priceNote shouldBe "Suggested contribution: €10-15"
    }

    @Test
    fun `reads the Time line of Saturday Night Live Standup as its start, after the doors (#6686)`() {
        val show = scrape("thewall-events-page-last.html").first { it.title.startsWith("SATURDAY NIGHT LIVE STANDUP") }

        show.doorsTime shouldBe LocalTime.of(18, 0)
        show.startTime shouldBe LocalTime.of(18, 30)
    }

    @ParameterizedTest
    @CsvSource(
        delimiter = ';',
        nullValues = ["-"],
        textBlock = """
        This is a paid show.DOORS 19:30 | SHOW 20:30           ; 19:30 ; 20:30
        If you stay, pay. Doors: 17:00 Show starts: 17:30      ; 17:00 ; 17:30
        Doors 7pm Showtime 8:30 Free Entry + Donation based.   ; 19:00 ; 20:30
        Doors: 8:00 PM | Show: 8:30                            ; 20:00 ; 20:30
        * Date: Check listing * Time: 6:30 PM (doors open 6pm) ; 18:00 ; 18:30
        Time: 6:30 (doors open 6pm)                            ; 18:00 ; 18:30
        Doors 7pm | Show: 8pm | Time: 6:30 PM                  ; 19:00 ; 20:00
        Running time: 2h                                       ; -     ; 20:45
        Doors: 6 .30                                           ; -     ; 20:45
        Show ends at 22:00. Doors in the back.                 ; -     ; 20:45"""
    )
    fun `reads the doors and the show time from the text, else keeps the JSON-LD start (#6686)`(
        text: String,
        doors: LocalTime?,
        start: LocalTime
    ) {
        val show = scraper.scrape(Jsoup.parse(offerEvent(0, text), url), url).single()

        show.doorsTime shouldBe doors
        show.startTime shouldBe start
    }

    private fun offerEvent(
        price: Int,
        description: String = ""
    ) = """
        <script type="application/ld+json">
        {"@context": "https://schema.org", "@type": "Event", "name": "Comedy Therapy", "description": "$description",
         "url": "https://spotagig.eu/events/2026-12-25-lena-stolby-comedy-therapy/", "startDate": "2026-12-25T20:45:00",
         "offers": [{"@type": "Offer", "name": "Eventbrite", "url": "https://www.eventbrite.com/e/2006495305472",
                     "price": $price, "priceCurrency": "EUR", "availability": "https://schema.org/InStock"}]}
        </script>
        """.trimIndent()

    @Test
    fun `reads the clock as Berlin time, ignoring the +00 00 offset`() {
        scrape("thewall-events.html").first { it.title == "Meanwhile in Berlin.." }.startTime shouldBe LocalTime.of(20, 45)
    }

    @Test
    fun `keeps a guest producer as promoter and drops the club's own productions`() {
        val events = scrape("thewall-events.html")

        events.first { it.title.startsWith("The Kee News") }.promoters shouldContainExactly listOf("The Kee Comedy")
        events.first { it.title.startsWith("SASHA NEZLOBIN") }.promoters.shouldBeEmpty()
    }

    @Test
    fun `reads a partial page`() {
        val events = scrape("thewall-events-page-last.html")

        events shouldHaveSize 3
        events.first().eventDate shouldBe LocalDate.of(2027, 1, 16)
    }

    @Test
    fun `returns nothing for a page without JSON-LD`() {
        scraper.scrape(Jsoup.parse("<html><body></body></html>", url), url).shouldBeEmpty()
    }
}
