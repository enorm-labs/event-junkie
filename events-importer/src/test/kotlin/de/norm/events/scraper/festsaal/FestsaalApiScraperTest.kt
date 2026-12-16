package de.norm.events.scraper.festsaal

import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import de.norm.events.event.ArtistRole
import de.norm.events.event.EventType
import de.norm.events.scraper.LogFields
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.fixtureText
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotContain
import io.kotest.matchers.string.shouldStartWith
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalTime

/**
 * Unit tests for [FestsaalApiScraper].
 *
 * Parses a saved snapshot of Festsaal Kreuzberg's Wagtail CMS API response
 * (`/api/v2/pages/?type=home.EventPage`) for deterministic, offline-safe testing
 * without HTTP fetching.
 */
class FestsaalApiScraperTest {
    private val scraper = FestsaalApiScraper()

    private val events: List<ScrapedEvent> by lazy {
        scraper.scrape(fixtureText("festsaal/festsaal-api.json"))
    }

    private fun event(sourceId: String): ScrapedEvent = events.first { it.sourceId == sourceId }

    @Test
    fun `reads the presenters as promoters and the text blocks as the description`() {
        // Three events from the API on 2026-09-30, with `presenters` and `layouts` requested.
        val json = fixtureText("festsaal/festsaal-api-presenters.json")
        val byTitle = scraper.scrape(json).associateBy { it.title }

        byTitle.getValue("Kontrollverlust").promoters shouldBe listOf("All Rooms Concerts")
        byTitle.getValue("OK KID").promoters shouldBe emptyList()
        byTitle.getValue("OK KID").description!! shouldStartWith "OK KID „Komm, wir bleiben stehen“ Tour 2026"
        // nand has only the heading over a partner logo: no description, and the heading is not one.
        byTitle.getValue("nand").description.shouldBeNull()
    }

    @Test
    fun `reads the promoters a präsentiert von text block credits and drops the block from the description`() {
        // Five events from the API on 2026-10-11, whose credits are text blocks (#3098).
        val json = fixtureText("festsaal/festsaal-api-text-credits.json")
        val byTitle = scraper.scrape(json).associateBy { it.title }

        byTitle.getValue("Mal Élevé").promoters shouldBe listOf("Wallcitymusic")
        byTitle.getValue("Mach One").promoters shouldBe listOf("Wird Schon Records")
        byTitle.getValue("Muff Potter").promoters shouldBe listOf("Loft", "Visions", "ByteFM")
        // A `presenters` entry and a text credit for the same company give one promoter.
        byTitle.getValue("Thundermother").promoters shouldBe listOf("Landstreicher")
        // `wird präsentiert von` is a bare heading over a logo here: no promoter, and no description line.
        byTitle.getValue("Karate Andi").promoters shouldBe emptyList()
        byTitle.values.mapNotNull { it.description }.joinToString("\n") shouldNotContain Regex("präsentiert von", RegexOption.IGNORE_CASE)
    }

    @Test
    fun `splits a credit on commas and a space-padded ampersand only, and reads the wird präsentiert von spelling`() {
        val parsed =
            scraper.scrape(
                apiWithText(
                    "<p>Die Band spielt live.</p>" +
                        "<p><b>wird präsentiert von Kunst&amp;Krawall, All Rooms Concerts &amp; EgoFM</b></p>"
                )
            )

        parsed.single().promoters shouldBe listOf("Kunst&Krawall", "All Rooms Concerts", "EgoFM")
        parsed.single().description shouldBe "Die Band spielt live."
    }

    // Event 13985 split the car dealer Riller & Schnauck into two promoters (#5000).
    @Test
    fun `keeps a credited company whose own name carries a spaced ampersand`() {
        val parsed = scraper.scrape(apiWithText("<p>präsentiert von Helios, Mini, IHK Berlin, Riller &amp; Schnauck</p>"))

        parsed.single().promoters shouldBe listOf("Helios", "Mini", "IHK Berlin", "Riller & Schnauck")
    }

    @Test
    fun `parts the description's paragraphs with a blank line, a double line break too, and keeps list items one to a line`() {
        // Event 1589: two <p> blocks, the first split by <br/><br/>, were joined with single line breaks.
        val parsed =
            scraper.scrape(
                apiWithText(
                    "<p>Zwei Erkenntnisse:<br/><br/>1.) Ein Wunder<br/>2.) Freundschaft und Chaos.</p>" +
                        "<p>Danach wird Stille einkehren.</p><ul><li>Berlin</li><li>Köln</li></ul>"
                )
            )

        parsed.single().description shouldBe
            "Zwei Erkenntnisse:\n\n1.) Ein Wunder\n2.) Freundschaft und Chaos.\n\nDanach wird Stille einkehren.\n\nBerlin\nKöln"
    }

    @Test
    fun `keeps a description paragraph that only mentions a presentation`() {
        val parsed = scraper.scrape(apiWithText("<p>Ende des Jahres präsentiert Monchi sein Buch auf einer Lesetour.</p>"))

        parsed.single().promoters shouldBe emptyList()
        parsed.single().description shouldBe "Ende des Jahres präsentiert Monchi sein Buch auf einer Lesetour."
    }

    @Test
    fun `parses every event in the API response`() {
        events shouldHaveSize 78
    }

    @Test
    fun `maps all fields of a representative concert`() {
        val elenaRose = event("festsaal:elena-rose-2026")
        elenaRose.title shouldBe "ELENA ROSE"
        elenaRose.subtitle shouldBe "EUROPE TOUR 2026"
        elenaRose.eventType shouldBe "CONCERT"
        elenaRose.eventDate shouldBe LocalDate.of(2026, 7, 10)
        elenaRose.doorsTime shouldBe LocalTime.of(19, 30)
        elenaRose.startTime shouldBe LocalTime.of(20, 30)
        elenaRose.genre shouldBe "Pop"
        elenaRose.imageUrl shouldBe
            "https://v2.files.funkhaus.io/fsk-1170-media/original_images/ELENA-ROSE-EUROPA-TOUR_1920x1005_event_fb.jpg"
        elenaRose.ticketUrl shouldBe "https://ticket.deputamadreclub.eu/elena26bln/"
        elenaRose.status shouldBe "SCHEDULED"
        elenaRose.soldOut shouldBe false
        elenaRose.artists shouldContainExactly listOf(ScrapedArtist("ELENA ROSE", ArtistRole.HEADLINER, titleDerived = true))
    }

    @Test
    fun `mints no artist for a league billed under its own name`() {
        val dltlly = event("festsaal:dltlly-september-2026")
        dltlly.title shouldBe "DLTLLY"
        dltlly.subtitle shouldBe "13th Birthday"
        dltlly.eventType shouldBe "CONCERT"
        dltlly.genre shouldBe "Hip-Hop"
        dltlly.artists.shouldBeEmpty()
    }

    @Test
    fun `builds the public source URL and stable sourceId from the slug, not the admin host`() {
        val elenaRose = event("festsaal:elena-rose-2026")
        elenaRose.sourceUrl shouldBe "https://festsaal-kreuzberg.de/de/programm/elena-rose-2026/"
        elenaRose.sourceId shouldBe "festsaal:elena-rose-2026"
    }

    @Test
    fun `appends the structured support act after the title headliner`() {
        val internationalMusic = event("festsaal:INTERNATIONAL-MUSIC")
        internationalMusic.genre shouldBe "Krautrock"
        internationalMusic.artists shouldContainExactly
            listOf(
                ScrapedArtist("INTERNATIONAL MUSIC", ArtistRole.HEADLINER, titleDerived = true),
                ScrapedArtist("Gregor", ArtistRole.SUPPORT)
            )
    }

    @Test
    fun `captures the sold-out flag without changing the status`() {
        val bosse = event("festsaal:bosse-2026")
        bosse.soldOut shouldBe true
        bosse.status shouldBe "SCHEDULED"
    }

    @Test
    fun `schedules a moved-date event on its new date`() {
        val festaJunina = event("festsaal:festa-junina-26")
        // The row is the new date, so the show happens on it; POSTPONED struck it out on the site.
        festaJunina.status shouldBe "SCHEDULED"
        // The event now happens on changed_date (2026-08-01), not the original date (2026-06-27).
        festaJunina.eventDate shouldBe LocalDate.of(2026, 8, 1)
    }

    // Holly Humberstone's show carried this on 2026-09-27 and read as on (#1816).
    @Test
    fun `maps a moved-unknown event to POSTPONED on its original date`() {
        val postponed = scraper.scrape(apiWith(status = "moved_unknown")).single()

        postponed.status shouldBe "POSTPONED"
        postponed.eventDate shouldBe LocalDate.of(2026, 9, 27)
    }

    @Test
    fun `defaults an unknown status to SCHEDULED and names the event in the warning`() {
        val (events, warnings) = withWarnings { scraper.scrape(apiWith(status = "moved_somewhere")) }

        events.single().status shouldBe "SCHEDULED"
        warnings
            .single()
            .keyValuePairs
            .single { it.key == LogFields.EVENT_SOURCE_ID }
            .value shouldBe "festsaal:holly-humberstone-2026"
    }

    @Test
    fun `maps a transferred event to RELOCATED`() {
        event("festsaal:live-wrestling-07-2026").status shouldBe "RELOCATED"
    }

    @Test
    fun `reads a transferred show's destination from its change note`() {
        // Five events from the API on 2026-09-30, with `changed_text` and `new_location` requested.
        val json = fixtureText("festsaal/festsaal-api-relocations.json")
        val stored =
            scraper.scrape(json).associate {
                it.title to it.toEventEntity(venueId = 1L, venueSlug = "festsaal-kreuzberg", eventSourceId = 1L)
            }

        stored.getValue("nand").relocatedTo shouldBe "Lido"
        stored.getValue("Angine De Poitrine").relocatedTo shouldBe "Astra Kulturhaus"
        stored.getValue("\$ONO\$ CLIQ").relocatedTo shouldBe "Bi Nuu"
        stored.values.filter { it.relocatedTo != null }.forEach { it.status shouldBe "RELOCATED" }
        // A custom status and a stale "verlegt" template on a scheduled row move nothing.
        listOf("MONCHI", "Yard Act").forEach {
            stored.getValue(it).status shouldBe "SCHEDULED"
            stored.getValue(it).relocatedTo.shouldBeNull()
        }
    }

    @Test
    fun `falls back to the structured new location when the change note names none`() {
        val json =
            """{"items":[{"id":1,"meta":{"slug":"moved"},"title":"Moved","date":"2026-10-22","status":"transferred",""" +
                """"changed_text":"<p>Die Show wurde verlegt.</p>","new_location":"Lido"}]}"""
        val moved = scraper.scrape(json).single()

        moved.toEventEntity(venueId = 1L, venueSlug = "festsaal-kreuzberg", eventSourceId = 1L).relocatedTo shouldBe "Lido"
    }

    @Test
    fun `treats a custom status as scheduled and parses the plain decimal price`() {
        val mokaEfti = event("festsaal:moka-efti")
        mokaEfti.status shouldBe "SCHEDULED"
        mokaEfti.pricePresale shouldBe BigDecimal("51.80")
    }

    @Test
    fun `tolerates a missing genre`() {
        event("festsaal:bluthund-festsaal").genre.shouldBeNull()
    }

    @Test
    fun `drops a food fair and keeps the market and the night beside it`() {
        val json =
            """{"items":[""" +
                """{"id":1,"meta":{"slug":"pink-food-festival-2027"},"title":"Pink Food Festival","date":"2027-02-21",""" +
                """"genre":{"title":"Food Festival"}},""" +
                """{"id":2,"meta":{"slug":"street-food"},"title":"Berlin Street Food Sunday","date":"2027-03-07"},""" +
                """{"id":3,"meta":{"slug":"xmas-market"},"title":"Kreuzberg Xmas Market","date":"2026-12-20"},""" +
                """{"id":4,"meta":{"slug":"soul-food"},"title":"Soul Food Night","date":"2027-01-15","genre":{"title":"Soul"}}]}"""

        scraper.scrape(json).map { it.sourceId } shouldBe listOf("festsaal:xmas-market", "festsaal:soul-food")
    }

    @Test
    fun `types a wrestling show as SHOW and mints no artist from its title`() {
        val wrestling = event("festsaal:live-wrestling-07-2026")
        wrestling.eventType shouldBe "SHOW"
        wrestling.artists.shouldBeEmpty()
    }

    @Test
    fun `types a festa as PARTY and mints no artist from its title`() {
        val festaJunina = event("festsaal:festa-junina-26")
        festaJunina.eventType shouldBe "PARTY"
        festaJunina.artists.shouldBeEmpty()
    }

    @Test
    fun `types a carnival as PARTY and mints no artist from its title`() {
        // Event 18780.
        val carnival = scraper.scrape(fixtureText("festsaal/festsaal-api-carnival.json")).single()

        carnival.title shouldBe "Carnaval Baile da Bossa"
        carnival.eventType shouldBe EventType.PARTY.name
        carnival.artists.shouldBeEmpty()
        carnival.genre shouldBe "Samba"
        // The page keeps the CMS template note "musste das Konzert leider abgesagt werden" under no status.
        carnival.status shouldBe "SCHEDULED"
        scraper
            .scrape(apiWithSubtitle("Karneval in Kreuzberg", "Samba, Frevo, Axé"))
            .single()
            .eventType shouldBe EventType.PARTY.name
    }

    @Test
    fun `types a night whose subtitle says legt auf as PARTY and bills the DJs it names`() {
        // Event 7389.
        val night = scraper.scrape(apiWithSubtitle("Flugmodus", "Arnim legt auf + RAEDY")).single()

        night.eventType shouldBe EventType.PARTY.name
        night.artists shouldContainExactly listOf(ScrapedArtist("Arnim", ArtistRole.HEADLINER), ScrapedArtist("RAEDY", ArtistRole.SUPPORT))
        scraper
            .scrape(apiWithSubtitle("Festa Junina", "NEUJAHRS PARTY"))
            .single()
            .artists
            .shouldBeEmpty()
    }

    @Test
    fun `bills a showcase's acts from its mit subtitle and not its title`() {
        // Event 15634.
        val showcase = scraper.scrape(apiWithSubtitle("FritzSessions XXL", "mit Cordoba78, Lotta, Mika Noé, Paula Dalla Corte, Roya")).single()

        showcase.eventType shouldBe EventType.CONCERT.name
        showcase.artists.map { it.name } shouldContainExactly listOf("Cordoba78", "Lotta", "Mika Noé", "Paula Dalla Corte", "Roya")
        showcase.artists.map { it.role }.distinct() shouldContainExactly listOf(ArtistRole.HEADLINER)
    }

    @Test
    fun `keeps the headliner of a concert whose mit subtitle names one guest`() {
        val concert = scraper.scrape(apiWithSubtitle("Elena Rose", "mit Ludwig Otto Henze")).single()

        concert.artists shouldContainExactly listOf(ScrapedArtist("Elena Rose", ArtistRole.HEADLINER, titleDerived = true))
    }

    @Test
    fun `keeps a concert whose subtitle names a tour or an after-show, with its headliner`() {
        listOf("Indie Rave Tour 2026", "+ Aftershow: FISH'N'CANDY", "+ Aftershow: Arnim legt auf").forEach { subtitle ->
            val concert = scraper.scrape(apiWithSubtitle("Elena Rose", subtitle)).single()

            concert.eventType shouldBe EventType.CONCERT.name
            concert.artists shouldContainExactly listOf(ScrapedArtist("Elena Rose", ArtistRole.HEADLINER, titleDerived = true))
        }
    }

    @Test
    fun `types markets and open-air event series as OTHER with no artists`() {
        val market = event("festsaal:Japanmarkt-Dezember-26")
        market.eventType shouldBe "OTHER"
        market.artists.shouldBeEmpty()

        val openAir = event("festsaal:Just-Taylor-Open-Air")
        openAir.eventType shouldBe "OTHER"
        openAir.artists.shouldBeEmpty()
    }

    @Test
    fun `keeps a concert whose subtitle - not title - is an open-air format note`() {
        // "¡Wepa! Bunny" (subtitle "Open Air"): the open-air marker is only an event-name
        // signal in the title, so this stays a concert with its headliner intact.
        val wepaBunny = event("festsaal:wepa-bunny")
        wepaBunny.eventType shouldBe "CONCERT"
        wepaBunny.artists shouldContainExactly listOf(ScrapedArtist("¡Wepa! Bunny", ArtistRole.HEADLINER, titleDerived = true))
    }

    @Test
    fun `types a night whose genre node names an event kind by that kind, with no genre and no artist`() {
        val market = scraper.scrape(apiWithGenre("BIG QUEER MARKET", "Markt")).single()
        market.eventType shouldBe EventType.OTHER.name
        market.genre.shouldBeNull()
        market.artists.shouldBeEmpty()

        val podcast = event("festsaal:bohniger-wachmacher-2026")
        podcast.eventType shouldBe EventType.SHOW.name
        podcast.genre.shouldBeNull()
        podcast.artists.shouldBeEmpty()

        val twentiesParty = event("festsaal:Bohème-Sauvage-Berlin")
        twentiesParty.eventType shouldBe EventType.PARTY.name
        twentiesParty.genre.shouldBeNull()
        twentiesParty.artists.shouldBeEmpty()
    }

    @Test
    fun `lets a festival title win over a show genre`() {
        val festival = scraper.scrape(apiWithGenre("THE DRAG FESTIVAL BERLIN", "Drag Show")).single()

        festival.eventType shouldBe EventType.FESTIVAL.name
        festival.genre.shouldBeNull()
        festival.artists.shouldBeEmpty()
    }

    @Test
    fun `keeps a concert whose genre names no event kind as a whole word`() {
        listOf("Rock", "Showgaze", "Marktschreier Punk").forEach { genre ->
            val concert = scraper.scrape(apiWithGenre("Black Market Karma", genre)).single()

            concert.eventType shouldBe EventType.CONCERT.name
            concert.genre shouldBe genre
            concert.artists shouldContainExactly listOf(ScrapedArtist("Black Market Karma", ArtistRole.HEADLINER, titleDerived = true))
        }
    }

    @Test
    fun `types a night filed under the Festival genre as a festival, with no genre and no artist`() {
        // In The Mountains: a queer art festival whose genre node says "Festival" (#1952).
        val json =
            """
            {"items": [{"id": 1, "meta": {"slug": "in-the-mountains"}, "title": "In The Mountains",
              "sub_title": "Queer art festival from South Caucasus", "date": "2026-09-26", "status": null,
              "genre": {"id": 99, "title": "Festival"}}]}
            """.trimIndent()
        val festival = scraper.scrape(json).single()

        festival.eventType shouldBe EventType.FESTIVAL.name
        festival.genre.shouldBeNull()
        festival.artists.shouldBeEmpty()
    }

    @Test
    fun `returns an empty list when the payload has no items`() {
        scraper.scrape("""{"meta":{"total_count":0},"items":[]}""").shouldBeEmpty()
    }

    @Test
    fun `returns an empty list for a payload without an items array`() {
        scraper.scrape("{}").shouldBeEmpty()
    }

    @Test
    fun `returns an empty list for an unparseable body`() {
        scraper.scrape("not json at all").shouldBeEmpty()
    }

    /** One event with [status], shaped like the live API row; `changed_date` is null, as it was. */
    private fun apiWith(status: String): String =
        """
        {"items": [{"id": 1, "meta": {"slug": "holly-humberstone-2026"}, "title": "Holly Humberstone",
          "date": "2026-09-27", "status": "$status", "changed_date": null, "changed_text": ""}]}
        """.trimIndent()

    /** One scheduled event with [title] and [subtitle], and no genre. */
    private fun apiWithSubtitle(
        title: String,
        subtitle: String
    ): String =
        """
        {"items": [{"id": 1, "meta": {"slug": "night"}, "title": "$title", "sub_title": "$subtitle",
          "date": "2026-09-13", "status": null}]}
        """.trimIndent()

    /** One scheduled event with [title] and a `genre` node of [genre]. */
    private fun apiWithGenre(
        title: String,
        genre: String
    ): String =
        """
        {"items": [{"id": 1, "meta": {"slug": "night"}, "title": "$title", "date": "2026-10-11", "status": null,
          "genre": {"id": 7, "title": "$genre"}}]}
        """.trimIndent()

    // Event 13985 billed its title, `Energy Live mit Lea`, as the act.
    @Test
    fun `bills the act after mit, and keeps an act whose mit names its own band`() {
        scraper.scrape(apiWithGenre("ENERGY LIVE mit Lea", "Pop")).single().artists shouldContainExactly
            listOf(ScrapedArtist("Lea", ArtistRole.HEADLINER, titleDerived = true))
        scraper
            .scrape(apiWithGenre("STOPPOK mit Band", "Rock"))
            .single()
            .artists
            .map { it.name } shouldContainExactly listOf("STOPPOK")
    }

    // Event 17396 billed its whole title as the act.
    @Test
    fun `bills the act after a mid-title night with`() {
        scraper.scrape(apiWithGenre("Music of the Mystics: Sufi Qawwali night with Fanna-Fi-Allah", "Qawwali")).single().artists shouldContainExactly
            listOf(ScrapedArtist("Fanna-Fi-Allah", ArtistRole.HEADLINER, titleDerived = true))
    }

    // `ANNA – Lass es Liebe sein` minted `Anna` (/artist-cleanup): the cast is a musical actress the title does not name.
    @Test
    fun `bills no headliner for a show of another act's songs`() {
        val parsed = scraper.scrape(apiWithText("<p>Anna – Lass es Liebe sein</p><p>Die Lieder von Rosenstolz &amp; Anna R. live</p>"))

        parsed.single().artists.shouldBeEmpty()
    }

    @Test
    fun `keeps the headliner of a band whose text mentions the songs of another`() {
        val parsed = scraper.scrape(apiWithText("<p>Die Band spielt die Lieder von gestern und heute.</p>"))

        parsed.single().artists.map { it.name } shouldContainExactly listOf("Band")
    }

    /** One scheduled event whose single `item_text` block holds [html]. */
    private fun apiWithText(html: String): String =
        """
        {"items": [{"id": 1, "meta": {"slug": "band"}, "title": "Band", "date": "2026-11-13",
          "layouts": [{"type": "layout_simple", "value": {"items": [{"type": "item_text", "value": {"text": "$html"}}]}}]}]}
        """.trimIndent()

    private fun <T> withWarnings(block: () -> T): Pair<T, List<ILoggingEvent>> {
        val root = LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME) as Logger
        val appender = ListAppender<ILoggingEvent>().apply { start() }
        root.addAppender(appender)
        return try {
            block() to appender.list.filter { it.level == ch.qos.logback.classic.Level.WARN }
        } finally {
            root.detachAppender(appender)
            appender.stop()
        }
    }

    @Test
    fun `reads a quiz show from its text, and bills nobody`() {
        // #4509, event 12954.
        val json =
            """
            {"items": [{"id": 1, "meta": {"slug": "show"}, "title": "Die Mehr Oder Weniger Gute Gewinne Gewinn Show", "sub_title": "mit Ludwig Otto Henze",
              "date": "2027-01-20", "status": null, "layouts": [{"value": {"items": [{"type": "item_text",
              "value": {"text": "<p>Eine Quiz- und Gameshow bei der jede:r mitspielt.</p>"}}]}}]}]}
            """.trimIndent()

        val night = scraper.scrape(json).single()

        night.eventType shouldBe EventType.QUIZ.name
        night.artists.shouldBeEmpty()
    }
}
