package de.norm.events.scraper.colosseum

import de.norm.events.event.ArtistRole
import de.norm.events.event.EventType
import de.norm.events.scraper.fixtureDocument
import de.norm.events.scraper.fixtureText
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.kotest.matchers.string.shouldStartWith
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalTime

/**
 * Unit tests for [ColosseumDetailPageScraper], against four live pages captured on 2026-09-22.
 *
 * Each fixture keeps the page's `wix-warmup-data` payload and drops the rendered Wix markup, which
 * carries nothing this parser reads. The four are the shapes the programme actually holds: a pair
 * written with minutes, a morning matinee whose listing time is the doors, a pair written without
 * them, and a page that states the labels and no clock.
 */
class ColosseumDetailPageScraperTest {
    private val scraper = ColosseumDetailPageScraper()

    private fun scrape(fixture: String) = scraper.scrape(fixtureDocument("colosseum/$fixture", URL), URL)

    @Test
    fun `reads the doors and start the event states, not the cloned boilerplate line`() {
        val event = scrape("colosseum-detail-kramer.html").shouldNotBeNull()

        // The page's own text says 18:30 / 19:30; its `about` says the house-wide 19 / 20 Uhr.
        event.doorsTime shouldBe LocalTime.of(18, 30)
        event.startTime shouldBe LocalTime.of(19, 30)
        event.eventDate shouldBe LocalDate.of(2026, 10, 5)
        event.sourceId shouldBe "colosseum:christoph-kramer"
    }

    @Test
    fun `a matinee whose listing time is the doors gets the later start from its own page`() {
        val event = scrape("colosseum-detail-gysi.html").shouldNotBeNull()

        // The Wix `startDate` is 11:00, which is the Einlass — storing it as the start is #1684.
        event.doorsTime shouldBe LocalTime.of(11, 0)
        event.startTime shouldBe LocalTime.of(11, 30)
    }

    @Test
    fun `a pair written without minutes is read like any other`() {
        val event = scrape("colosseum-detail-gene-krupa.html").shouldNotBeNull()

        // "Einlass: 17 Uhr / Beginn: 18 Uhr" — real, and indistinguishable from the boilerplate by
        // formatting alone, which is why the field it sits in decides.
        event.doorsTime shouldBe LocalTime.of(17, 0)
        event.startTime shouldBe LocalTime.of(18, 0)
    }

    @Test
    fun `a bold label and its clock in separate text nodes are read as one line`() {
        // Wix splits a styled line into one node per run, which is how six of the eighteen events
        // kept the listing's time after the first fix (#1684).
        val event = scrape("colosseum-detail-styled-label.html").shouldNotBeNull()

        event.doorsTime shouldBe LocalTime.of(19, 0)
        event.startTime shouldBe LocalTime.of(20, 0)
    }

    @Test
    fun `a pair equal to the boilerplate is still the event's own text`() {
        // Peter Sandberg states `Einlass: 19 Uhr / Beginn: 20 Uhr` in its rich content, the same
        // clocks the cloned `about` block carries. The field it sits in is what decides, and the
        // listing's 19:00 is this event's doors.
        val event = scrape("colosseum-detail-sandberg.html").shouldNotBeNull()

        event.doorsTime shouldBe LocalTime.of(19, 0)
        event.startTime shouldBe LocalTime.of(20, 0)
    }

    @Test
    fun `types the night from the event's own text`() {
        // Ali Siddiq's page calls him a storyteller of stand-up comedy.
        scrape("colosseum-detail-siddiq.html").shouldNotBeNull().eventType shouldBe EventType.COMEDY.name
        // Peter Sandberg is a composer and pianist.
        scrape("colosseum-detail-sandberg.html").shouldNotBeNull().eventType shouldBe EventType.CONCERT.name
        // A talk with a DJ names neither.
        scrape("colosseum-detail-gysi.html").shouldNotBeNull().eventType.shouldBeNull()
    }

    @Test
    fun `bills the bands under each LIVE MUSIK heading, and no other list (event 7467)`() {
        val text =
            listOf(
                "Samstag",
                "🎶 LIVE MUSIK",
                "",
                ">>> DIE HÖCHSTE EISENBAHN, DRANGSAL (TRIO), JOSI MILLER (LIVE), LIN",
                "🎙️ LIVE PODCAST",
                ">>> WIE WAR DER TAG, LIEBLING?",
                "Sonntag",
                "🎶 LIVE MUSIK",
                ">>> LOTTE UNPLUGGED DUO SHOW, DRANGSAL, cleomadita"
            )

        ColosseumDetailPageScraper.liveMusicActs(text).map { it.name to it.role } shouldBe
            listOf("Die Höchste Eisenbahn", "Drangsal", "Josi Miller", "Lin", "Lotte", "cleomadita").map { it to ArtistRole.HEADLINER }
    }

    @ParameterizedTest
    @CsvSource(
        delimiter = '|',
        value = [
            // Event 15077.
            "Der Podcast bietet einen geschützten Raum, in dem Menschen ihre Geschichten erzählen. | SHOW",
            "Ein Konzert, präsentiert vom Podcast der Woche. | CONCERT",
            "Stand-up-Comedy aus dem Podcast. | COMEDY",
            "Ein Gespräch mit einem DJ. | ''",
            "Er ist Rechtsanwalt, Autor, Podcaster und Politiker. | ''"
        ]
    )
    fun `types a podcast recorded live as a show, after the comedy and concert cues`(
        paragraph: String,
        type: String
    ) {
        ColosseumDetailPageScraper.typeOf(listOf(paragraph)) shouldBe type.ifEmpty { null }
    }

    @Test
    fun `stores the event's own text as the description, not the cloned about block`() {
        val description = scrape("colosseum-detail-kramer.html").shouldNotBeNull().description.shouldNotBeNull()

        description shouldStartWith "Einlass: 18:30 Uhr\n\nBeginn: 19:30 Uhr\n\n"
        description shouldContain "»Wolkenberührpunkt« ist ein Roman"
        // The `about` block every event inherits is a Dustin O'Halloran biography (#4686).
        description shouldNotContain "Halloran"
    }

    @Test
    fun `joins the wrapped lines of a pasted text and keeps the real paragraphs (event 17014)`() {
        val pasted =
            listOf(
                "Einlass: 19 Uhr",
                "Beginn: 20 Uhr",
                "",
                "Koki Nakano is one of the most prominent composers thanks to his unique ability to explore uncharted territories both in the modern",
                "classical and electronic music scenes. He is an avant gardist pianist surrounded by many renowned tastemakers in contemporary Art",
                "(Kohei Nawa) fields. It also explains why dance is such a big part",
                "of his work.",
                "For his new tour, he brings Alter Day to life in concert",
                "",
                "and a line after an empty paragraph stays apart"
            )

        ColosseumDetailPageScraper.unwrapped(pasted) shouldBe
            listOf(
                "Einlass: 19 Uhr",
                "Beginn: 20 Uhr",
                "Koki Nakano is one of the most prominent composers thanks to his unique ability to explore uncharted territories both in the modern " +
                    "classical and electronic music scenes. He is an avant gardist pianist surrounded by many renowned tastemakers in contemporary Art " +
                    "(Kohei Nawa) fields. It also explains why dance is such a big part of his work.",
                "For his new tour, he brings Alter Day to life in concert",
                "and a line after an empty paragraph stays apart"
            )
    }

    @Test
    fun `takes the ticket's own price, the figure the page labels Preis`() {
        // Investment: "Standard (15€ + 1,5€ Gebühr)", Preis 16,50 €; the listing's checkout total is 16,91 € (#1954).
        val event = scrape("colosseum-detail-ticket-price.html").shouldNotBeNull()

        event.pricePresale shouldBe BigDecimal("16.50")
        event.priceNote.shouldBeNull()
    }

    @Test
    fun `leaves the price to the listing when the page sells no ticket itself`() {
        scrape("colosseum-detail-gysi.html").shouldNotBeNull().pricePresale.shouldBeNull()
    }

    @Test
    fun `a page without the warmup payload yields nothing`() {
        scraper.scrape(Jsoup.parse("<html><body><p>Wartung</p></body></html>", URL), URL).shouldBeNull()
    }

    @Test
    fun `an event stating no clock at all keeps the listing's time and gets no doors`() {
        // No live event does this today; the path exists because the house edits these lines by hand.
        val page =
            Jsoup.parse(
                fixtureText("colosseum/colosseum-detail-kramer.html")
                    .replace("Einlass: 18:30 Uhr", "Einlass:")
                    .replace("Beginn: 19:30 Uhr", "Beginn:"),
                URL
            )
        val event = scraper.scrape(page, URL).shouldNotBeNull()

        event.doorsTime.shouldBeNull()
        event.startTime shouldBe LocalTime.of(19, 30)
    }

    private companion object {
        const val URL = "https://www.colosseumberlin.com/details-registrierung/christoph-kramer"
    }
}
