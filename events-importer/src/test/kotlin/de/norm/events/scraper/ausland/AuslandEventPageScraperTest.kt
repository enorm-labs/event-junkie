package de.norm.events.scraper.ausland

import de.norm.events.scraper.UNRESOLVED_EVENT_DATE
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.kotest.matchers.string.shouldStartWith
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalTime

class AuslandEventPageScraperTest {
    private val scraper = AuslandEventPageScraper()
    private val frictiveUrl = "https://ausland.berlin/event/lorena-izquierdo-mizuki-ishikawa-matthias-koole-frictive-frequencies"

    @Test
    fun `reads the doors, the start and the price note of a concert night`() {
        val event = scraper.scrape(fixtureDocument("ausland/ausland-event-frictive-frequencies.html", frictiveUrl), frictiveUrl).shouldNotBeNull()

        event.title shouldBe "Lorena Izquierdo / Mizuki Ishikawa / Matthias Koole / Frictive Frequencies"
        event.eventDate shouldBe UNRESOLVED_EVENT_DATE
        event.doorsTime shouldBe LocalTime.of(19, 0)
        event.startTime shouldBe LocalTime.of(20, 0)
        event.priceNote shouldBe "Tickets (only at the door) from 10+ €"
        event.priceBoxOffice shouldBe BigDecimal("10")
        event.sourceId shouldBe "ausland:lorena-izquierdo-mizuki-ishikawa-matthias-koole-frictive-frequencies"
    }

    @Test
    fun `keeps the text up to the house's accessibility notes`() {
        val description =
            scraper
                .scrape(
                    fixtureDocument("ausland/ausland-event-frictive-frequencies.html", frictiveUrl),
                    frictiveUrl
                )?.description
                .shouldNotBeNull()

        description shouldStartWith "Lorena Izquierdo (voice)\nMizuki Ishikawa (electronics, objects)\nMatthias Koole (Guitar)\n\nDoors open 19h"
        description shouldContain "The concert series Frictive Frequencies"
        description shouldNotContain "Accessibility"
        description shouldNotContain "Next and last date"
    }

    @Test
    fun `reads the German text without the line-up disclaimer`() {
        val url = "https://ausland.berlin/de/event/lorena-izquierdo-mizuki-ishikawa-matthias-koole-frictive-frequencies"
        val description = scraper.description(fixtureDocument("ausland/ausland-event-frictive-frequencies-de.html", url)).shouldNotBeNull()

        description shouldContain "Einlass 19 Uhr | Konzert+Gespräche 20 Uhr"
        description shouldContain "Die Konzertreihe Frictive Frequencies"
        description shouldNotContain "Änderungen der Line-ups"
    }

    @Test
    fun `reads free entry as the price note and no doors where none is stated`() {
        val url = "https://ausland.berlin/event/eclat-crew-music-making-meetup-1"
        val event = scraper.scrape(fixtureDocument("ausland/ausland-event-eclat-crew.html", url), url).shouldNotBeNull()

        event.priceNote shouldBe "Free entry, registration required."
        event.priceBoxOffice.shouldBeNull()
        event.doorsTime.shouldBeNull()
    }

    @Test
    fun `reads a donation range as the price note`() {
        val url = "https://ausland.berlin/event/vinyl-hours-record-club"
        val event = scraper.scrape(fixtureDocument("ausland/ausland-event-vinyl-hours.html", url), url).shouldNotBeNull()

        event.priceNote shouldBe "Donation suggestion: € 5,00 - € 20"
        event.priceBoxOffice.shouldBeNull()
    }

    @Test
    fun `sets paragraphs a blank line apart and keeps the lines of one together (event 8080)`() {
        val url = "https://ausland.berlin/event/vinyl-hours-record-club"
        val description = scraper.scrape(fixtureDocument("ausland/ausland-event-vinyl-hours.html", url), url)?.description.shouldNotBeNull()

        description shouldContain
            "The only request we make is simple:\npresent one side of a record, and listen to the entire side together.\n\nFind your corner."
    }

    @Test
    fun `keeps the spaces around a word in its own span (#6054)`() {
        val url = "https://ausland.berlin/event/vinyl-hours-record-club"
        val description = scraper.scrape(fixtureDocument("ausland/ausland-event-vinyl-hours.html", url), url)?.description.shouldNotBeNull()

        description shouldContain "\nEach time, one Navigator is invited.\n"
    }

    @Test
    fun `reads a doors time labelled Open (#6249)`() {
        val event = scraper.scrape(eventPage("Open : 20:00 / Start : 20:30", "Ticket only at the Door €12.-"), frictiveUrl).shouldNotBeNull()

        event.doorsTime shouldBe LocalTime.of(20, 0)
        event.startTime shouldBe LocalTime.of(20, 30)
    }

    @Test
    fun `reads no doors time from an Open Stage`() {
        val event = scraper.scrape(eventPage("Open Stage 19:00", "Start 20:00"), frictiveUrl).shouldNotBeNull()

        event.doorsTime.shouldBeNull()
        event.startTime shouldBe LocalTime.of(20, 0)
    }

    @Test
    fun `stores the one euro figure of a price line as the box-office price and keeps the line as the note (#6308)`() {
        val lines =
            mapOf(
                // Events 17577, 11698 and 11920.
                "Tickets: 12€ at door only" to "Tickets: 12€ at door only",
                "Start 20:30<br>Ticket only at the door €12.-" to "Start 20:30\nTicket only at the door €12.-",
                "doors 19:30m, music/content 20h<br>12+ € (at the door)" to "doors 19:30m, music/content 20h\n12+ € (at the door)",
                "Tickets 8,50 €" to "Tickets 8,50 €"
            )

        lines.forEach { (paragraph, note) ->
            val event = scraper.scrape(eventPage(paragraph), frictiveUrl).shouldNotBeNull()

            event.priceNote shouldBe note
            event.priceBoxOffice shouldBe if (note.contains("8,50")) BigDecimal("8.50") else BigDecimal("12")
        }
    }

    @Test
    fun `keeps two figures, a range, a donation or a presale figure as a note only (#6308)`() {
        listOf(
            "Tickets 10€ / 12€ reduced",
            "Presale 10€ | Door 12€",
            "Tickets 10-15 €",
            "Tickets 10 – 15 €",
            "Spende 10€",
            "Sliding scale, 10€ suggested",
            "Pay by donation, from 5€"
        ).forEach { line ->
            val event = scraper.scrape(eventPage(line), frictiveUrl).shouldNotBeNull()

            event.priceBoxOffice.shouldBeNull()
            event.priceNote.shouldNotBeNull()
        }
    }

    @Test
    fun `returns null for a page without an event article`() {
        scraper.scrape(Jsoup.parse("<html><body><p>Not found</p></body></html>", frictiveUrl), frictiveUrl).shouldBeNull()
    }

    private fun eventPage(vararg paragraphs: String) =
        Jsoup.parse(
            """<article class="event"><div class="col50 right"><h2>Caroline / Cecilia Tallone / Chiseling Clouds</h2>""" +
                paragraphs.joinToString("") { "<p>$it</p>" } + "</div></article>",
            frictiveUrl
        )
}
