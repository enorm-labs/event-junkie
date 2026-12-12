package de.norm.events.scraper.volksbuehne

import de.norm.events.event.ArtistRole
import de.norm.events.event.EventType
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldStartWith
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import java.time.LocalDate
import java.time.LocalTime

class VolksbuehneEventPageScraperTest {
    private val scraper = VolksbuehneEventPageScraper()
    private val baseUri = "https://www.volksbuehne-berlin.de/"
    private val yearWithoutSummer = "volksbuehne/volksbuehne-event-a-year-without-summer.html"
    private val spaceAfrika = "volksbuehne/volksbuehne-event-space-afrika.html"
    private val spaceAfrikaEn = "volksbuehne/volksbuehne-event-space-afrika-en.html"

    @Test
    fun `reads the text, the JSON-LD image and the schema type`() {
        val page = scraper.scrape(fixtureDocument(yearWithoutSummer, baseUri)).shouldNotBeNull()

        page.description.shouldNotBeNull() shouldStartWith "BEATRICE CORDUA 1943 – 2025"
        page.imageUrl.shouldNotBeNull() shouldStartWith "https://www.volksbuehne-berlin.de/media/images/"
        page.eventType shouldBe EventType.SHOW
    }

    @Test
    fun `reads the English page's text for the second language`() {
        scraper.description(fixtureDocument(spaceAfrikaEn, baseUri)).shouldNotBeNull() shouldStartWith "Some music demands our attention."
        scraper.scrape(fixtureDocument(spaceAfrika, baseUri)).shouldNotBeNull().eventType shouldBe EventType.CONCERT
    }

    @Test
    fun `confirms a fallback type from the page and leaves a labelled one alone`() {
        val page = VolksbuehneEventPage(description = "Text", imageUrl = null, eventType = EventType.READING)
        val fallback = event(EventType.SHOW, typeIsFallback = true)
        val labelled = event(EventType.CONCERT, typeIsFallback = false)

        page.applyTo(fallback).eventType shouldBe EventType.READING.name
        page.applyTo(fallback).typeIsFallback shouldBe false
        page.applyTo(labelled).eventType shouldBe EventType.CONCERT.name
        page.applyTo(labelled).description shouldBe "Text"
    }

    @Test
    fun `fills a row's missing start time from the page's schema start and keeps a row's own`() {
        val page = scraper.scrape(fixtureDocument("volksbuehne/volksbuehne-event-cursed.html", baseUri)).shouldNotBeNull()
        val untimed = event(EventType.SHOW, typeIsFallback = true)

        page.startTime shouldBe LocalTime.of(19, 0)
        page.applyTo(untimed).startTime shouldBe LocalTime.of(19, 0)
        page.applyTo(untimed.copy(startTime = LocalTime.of(20, 0))).startTime shouldBe LocalTime.of(20, 0)
    }

    @Test
    fun `reads the shop link from the page's ticket block`() {
        val shop = "https://ticket.volksbuehne-berlin.de/eventim.webshop/webticket/shop?event=23750"

        scraper.scrape(fixtureDocument(spaceAfrika, baseUri)).shouldNotBeNull().ticketUrl shouldBe shop
        scraper.scrape(fixtureDocument(spaceAfrikaEn, baseUri)).shouldNotBeNull().ticketUrl shouldBe shop
        scraper
            .scrape(fixtureDocument(yearWithoutSummer, baseUri))
            .shouldNotBeNull()
            .ticketUrl
            .shouldBeNull()
    }

    @Test
    fun `skips a sold-out category and reads the next one with a link`() {
        val html =
            """<section class="texts"><section class="block text-block"><div class="text"><p>Text</p></div></section></section>""" +
                """<div class="activity-detail__tickets"><span class="ticket-button">TICKETS</span>""" +
                """<a class="ticket-button" href="/produktionen/row/20261103-1830/">TICKETS</a>""" +
                """<a class="ticket-button" href="https://ticket.volksbuehne-berlin.de/eventim.webshop/webticket/shop?event=1">TICKETS</a></div>"""
        val soldOut =
            """<section class="texts"><section class="block text-block"><div class="text"><p>Text</p></div></section></section>""" +
                """<div class="activity-detail__tickets"><span class="ticket-button">TICKETS</span></div>"""

        scraper.scrape(Jsoup.parse(html, baseUri)).shouldNotBeNull().ticketUrl shouldBe
            "https://ticket.volksbuehne-berlin.de/eventim.webshop/webticket/shop?event=1"
        scraper
            .scrape(Jsoup.parse(soldOut, baseUri))
            .shouldNotBeNull()
            .ticketUrl
            .shouldBeNull()
    }

    @Test
    fun `replaces a row's Tickets link to its own page with the page's shop (#5107)`() {
        val shop = "https://ticket.volksbuehne-berlin.de/eventim.webshop/webticket/shop?event=23931"
        val page = VolksbuehneEventPage(description = null, imageUrl = null, eventType = null, ticketUrl = shop)
        val row = event(EventType.SHOW, typeIsFallback = false)
        val ownShop = "https://ticket.volksbuehne-berlin.de/eventim.webshop/webticket/shop?event=1"

        page.applyTo(row.copy(ticketUrl = "/produktionen/row/20261103-1830/")).ticketUrl shouldBe shop
        page.applyTo(row.copy(ticketUrl = row.sourceUrl)).ticketUrl shouldBe shop
        page.applyTo(row).ticketUrl shouldBe shop
        page.applyTo(row.copy(ticketUrl = ownShop)).ticketUrl shouldBe ownShop
        page
            .copy(ticketUrl = null)
            .applyTo(row.copy(ticketUrl = "/produktionen/row/20261103-1830/"))
            .ticketUrl
            .shouldBeNull()
    }

    @Test
    fun `reads the writer line's names`() {
        scraper.scrape(fixtureDocument(yearWithoutSummer, baseUri)).shouldNotBeNull().writers shouldContainExactly listOf("Florentina Holzinger")
    }

    @Test
    fun `bills the writer line only on a concert the page types and the listing billed nobody`() {
        val writers = listOf("Mira Mann", "Isabel Lewis")
        val concert = VolksbuehneEventPage(description = null, imageUrl = null, eventType = EventType.CONCERT, writers = writers)
        val billed = event(EventType.SHOW, typeIsFallback = true).copy(artists = listOf(ScrapedArtist(name = "Limboboys", role = ArtistRole.HEADLINER)))

        concert.applyTo(event(EventType.SHOW, typeIsFallback = true)).artists shouldBe writers.map { ScrapedArtist(name = it, role = ArtistRole.HEADLINER) }
        concert.applyTo(billed).artists.map { it.name } shouldContainExactly listOf("Limboboys")
        concert.applyTo(event(EventType.CONCERT, typeIsFallback = false)).artists.shouldBeEmpty()
        concert
            .copy(eventType = EventType.SHOW)
            .applyTo(event(EventType.SHOW, typeIsFallback = true))
            .artists
            .shouldBeEmpty()
        concert
            .copy(eventType = EventType.READING)
            .applyTo(event(EventType.SHOW, typeIsFallback = true))
            .artists
            .shouldBeEmpty()
    }

    @Test
    fun `bills the second title line's mit names on a concert page with no writer line (#5373)`() {
        val page = scraper.scrape(fixtureDocument("volksbuehne/volksbuehne-event-low-signal.html", baseUri)).shouldNotBeNull()
        val cast = listOf("Dirk Bell", "Isabel Lewis", "Mira Mann", "Sara Neidorf", "Claire Vivianne Sobottke")

        page.eventType shouldBe EventType.CONCERT
        page.writers.shouldBeEmpty()
        page.cast shouldContainExactly cast
        page.applyTo(event(EventType.SHOW, typeIsFallback = true)).artists shouldBe cast.map { ScrapedArtist(name = it, role = ArtistRole.HEADLINER) }
    }

    @Test
    fun `bills a concert page's second title line after its part's name, and not the part (#6402)`() {
        val document = fixtureDocument("volksbuehne/volksbuehne-event-low-signal.html", baseUri)
        document.selectFirst("p.production__title_addition_2")!!.text(
            "Live Transmission Three mit Sophia Eisenhut, Isabel Lewis, Mira Mann, Jules Reidy, Ingo Reulecke"
        )

        scraper.scrape(document).shouldNotBeNull().cast shouldContainExactly
            listOf("Sophia Eisenhut", "Isabel Lewis", "Mira Mann", "Jules Reidy", "Ingo Reulecke")
    }

    @Test
    fun `bills a concert page's second title line that names the acts bare`() {
        val page = scraper.scrape(fixtureDocument("volksbuehne/volksbuehne-event-low-signal-bare.html", baseUri)).shouldNotBeNull()

        page.cast shouldContainExactly listOf("Mira Mann", "Isabel Lewis")
        page.applyTo(event(EventType.SHOW, typeIsFallback = true)).artists.map { it.name } shouldContainExactly listOf("Mira Mann", "Isabel Lewis")
    }

    @ParameterizedTest
    @CsvSource(
        delimiter = '|',
        value = [
            "MusicEvent | CTM 2027: Klara Lewis presents „Opening“, Radie Peat | '' | Klara Lewis;Radie Peat",
            "MusicEvent | CTM 2027: Dumama presents „This Moment is Also Fleeting“, Marina Herlop presents „Dja Dja“ | '' | Dumama;Marina Herlop",
            "MusicEvent | Low Signal | '' | ''",
            "MusicEvent | Olan Monk, Nick Klein | Ein Abend mit Freund*innen | ''",
            "TheaterEvent | Olan Monk, Nick Klein | '' | ''"
        ]
    )
    fun `bills a concert page's title that lists its acts when it has no title line (#5850)`(
        type: String,
        title: String,
        titleLine: String,
        names: String
    ) {
        val addition = if (titleLine.isEmpty()) "" else """<p class="production__title_addition">$titleLine</p>"""
        val html =
            """<script type="application/ld+json">{"@type": "$type", "name": "X"}</script>""" +
                """<h1 class="production__title"><a href="/produktionen/ctm/">$title</a></h1>$addition"""
        val page = scraper.scrape(Jsoup.parse(html)).shouldNotBeNull()
        val expected = names.split(';').filter { it.isNotBlank() }

        page.cast shouldContainExactly expected
        page.applyTo(event(EventType.SHOW, typeIsFallback = true)).artists.map { it.name } shouldContainExactly expected
    }

    @Test
    fun `leaves a staged work's cast line unbilled`() {
        val html =
            """<script type="application/ld+json">{"@type": "TheaterEvent", "name": "X"}</script>""" +
                """<p class="production__title_addition_2">mit Anna Beispiel und Ben Muster</p>"""
        val staged = scraper.scrape(Jsoup.parse(html)).shouldNotBeNull()
        val cast = VolksbuehneEventPage(description = null, imageUrl = null, eventType = EventType.SHOW, cast = listOf("Anna Beispiel", "Ben Muster"))

        staged.cast.shouldBeEmpty()
        staged.applyTo(event(EventType.SHOW, typeIsFallback = true)).artists.shouldBeEmpty()
        cast.applyTo(event(EventType.SHOW, typeIsFallback = true)).artists.shouldBeEmpty()
        cast
            .copy(eventType = EventType.CONCERT)
            .applyTo(event(EventType.SHOW, typeIsFallback = false))
            .artists
            .shouldBeEmpty()
    }

    @Test
    fun `prefers the writer line to the cast line`() {
        val page =
            VolksbuehneEventPage(
                description = null,
                imageUrl = null,
                eventType = EventType.CONCERT,
                writers = listOf("Mira Mann", "Isabel Lewis"),
                cast = listOf("Dirk Bell")
            )

        page.applyTo(event(EventType.SHOW, typeIsFallback = true)).artists.map { it.name } shouldContainExactly listOf("Mira Mann", "Isabel Lewis")
    }

    @ParameterizedTest
    @CsvSource(
        delimiter = '|',
        value = [
            "Between Concert, Reading, Rehearsal, and Happening",
            "Nach dem Roman von Anna Beispiel",
            "Regie: Anna Beispiel"
        ]
    )
    fun `reads no cast from a concert page's second title line that reads as a sentence or a credit`(line: String) {
        val html =
            """<script type="application/ld+json">{"@type": "MusicEvent", "name": "X"}</script>""" +
                """<p class="production__title_addition_2">$line</p>"""

        scraper
            .scrape(Jsoup.parse(html))
            .shouldNotBeNull()
            .cast
            .shouldBeEmpty()
    }

    @Test
    fun `types a festival bar as other`() {
        val html = """<script type="application/ld+json">{"@type": "SocialEvent", "name": "Community Bar"}</script>"""

        scraper.scrape(Jsoup.parse(html)).shouldNotBeNull().eventType shouldBe EventType.OTHER
    }

    @ParameterizedTest
    @CsvSource(
        delimiter = '|',
        value = [
            "Ballroom entstand als Antwort auf Ausschluss. | SHOW",
            "Between Worlds Kiki, präsentiert von Mother Mandhla. | SHOW",
            "Dieses Projekt möchte queere Liebesgeschichten auf der Tanzfläche sichtbar machen. | PARTY"
        ]
    )
    fun `types a social event from its text, a ball a show and a dance night a party`(
        text: String,
        type: EventType
    ) {
        val html =
            """<script type="application/ld+json">{"@type": "SocialEvent", "name": "X"}</script>""" +
                """<section class="texts"><section class="block text-block"><div class="text"><p>$text</p></div></section></section>"""

        scraper.scrape(Jsoup.parse(html)).shouldNotBeNull().eventType shouldBe type
    }

    @ParameterizedTest
    @CsvSource(
        delimiter = '|',
        value = [
            "Russendisko gegen den Krieg | PARTY",
            "Tangonacht | PARTY",
            "Milonga im Roter Salon | PARTY",
            "Disco Night | PARTY",
            "Community Bar | OTHER",
            "Discover the Archive | OTHER",
            "Diskurs: Theater und Krieg | OTHER",
            "Russendisko gegen den Krieg – eine lange Nacht mit Wladimir Kaminer, Musik aus Osteuropa und Gästen bis in den Morgen | PARTY"
        ]
    )
    fun `types a social event without a text from its name`(
        name: String,
        type: EventType
    ) {
        val html =
            """<script type="application/ld+json">{"@type": "SocialEvent", "name": "$name", """ +
                """"startDate": "2026-12-24T23:00:00+01:00", "endDate": "2026-12-25T04:00:00+01:00"}</script>"""

        scraper.scrape(Jsoup.parse(html)).shouldNotBeNull().eventType shouldBe type
    }

    @Test
    fun `lets a text that decides the type win over the name`() {
        val html =
            """<script type="application/ld+json">{"@type": "SocialEvent", "name": "Disco Ball"}</script>""" +
                """<section class="texts"><section class="block text-block"><div class="text"><p>Ein Ballroom-Abend mit Kategorien.</p></div></section></section>"""

        scraper.scrape(Jsoup.parse(html)).shouldNotBeNull().eventType shouldBe EventType.SHOW
    }

    @Test
    fun `reads the name when the text decides nothing`() {
        val html =
            """<script type="application/ld+json">{"@type": "SocialEvent", "name": "Tangonacht"}</script>""" +
                """<section class="texts"><section class="block text-block"><div class="text"><p>Jeden zweiten Dienstag im Salon.</p></div></section></section>"""

        scraper.scrape(Jsoup.parse(html)).shouldNotBeNull().eventType shouldBe EventType.PARTY
    }

    @Test
    fun `types a social event whose mit line bills a DJ as a party and bills its acts as DJs (event 16173)`() {
        val html =
            """<script type="application/ld+json">{"@type": "SocialEvent", "name": "CURSED New Year: A Psychic Liberation"}</script>""" +
                """<p class="production__title_addition_2">mit CEM, DJ Valentimes, Nic Krog + Angelo Harmsworth, Eleftheria</p>""" +
                """<section class="texts"><section class="block text-block"><div class="text"><p>Ein Raum für unerwartete Begegnungen, Noise und Nerds.</p></div></section></section>"""
        val page = scraper.scrape(Jsoup.parse(html)).shouldNotBeNull()
        val acts = listOf("CEM", "DJ Valentimes", "Nic Krog", "Angelo Harmsworth", "Eleftheria")

        page.eventType shouldBe EventType.PARTY
        page.cast shouldContainExactly acts
        page.applyTo(event(EventType.SHOW, typeIsFallback = true)).artists shouldBe acts.map { ScrapedArtist(name = it, role = ArtistRole.DJ) }
    }

    @Test
    fun `bills every act of event 16173's mit line in its only title line, a DJ's name in brackets left out`() {
        val html =
            """<script type="application/ld+json">{"@type": "SocialEvent", "name": "CURSED New Year: A Psychic Liberation"}</script>""" +
                """<p class="production__title_addition">mit CEM, DJ Valentimes, Nic Krog + Angelo Harmsworth, Eleftheria, """ +
                """DJ Puddle (Elizabeth Davis) + Hugo Esquinca, Amani Alquatrani + Nick Klein</p>"""
        val page = scraper.scrape(Jsoup.parse(html)).shouldNotBeNull()

        page.eventType shouldBe EventType.PARTY
        page.cast shouldContainExactly
            listOf(
                "CEM",
                "DJ Valentimes",
                "Nic Krog",
                "Angelo Harmsworth",
                "Eleftheria",
                "DJ Puddle",
                "Hugo Esquinca",
                "Amani Alquatrani",
                "Nick Klein"
            )
    }

    @Test
    fun `leaves a social event whose mit line names no DJ as other`() {
        val html =
            """<script type="application/ld+json">{"@type": "SocialEvent", "name": "Community Bar"}</script>""" +
                """<p class="production__title_addition_2">mit Anna Beispiel und Ben Muster</p>"""
        val page = scraper.scrape(Jsoup.parse(html)).shouldNotBeNull()

        page.eventType shouldBe EventType.OTHER
        page.cast.shouldBeEmpty()
    }

    @Test
    fun `returns nothing for a page without an event or a text`() {
        scraper.scrape(Jsoup.parse("<html><body><main></main></body></html>")).shouldBeNull()
    }

    private fun event(
        type: EventType,
        typeIsFallback: Boolean
    ) = ScrapedEvent(
        title = "Row",
        eventType = type.name,
        typeIsFallback = typeIsFallback,
        eventDate = LocalDate.of(2026, 11, 3),
        sourceUrl = "https://www.volksbuehne-berlin.de/produktionen/row/20261103-1830/",
        sourceId = "volksbuehne:row-20261103-1830"
    )
}
