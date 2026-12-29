package de.norm.events.scraper.kesselhaus

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import de.norm.events.event.ArtistRole
import de.norm.events.event.EventStatus
import de.norm.events.event.EventType
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.buildArtistsForEventType
import de.norm.events.scraper.fixtureDocument
import de.norm.events.scraper.fixtureText
import de.norm.events.scraper.isForChildren
import de.norm.events.scraper.resolvePostponement
import de.norm.events.scraper.stripFriendsTail
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.collections.shouldNotBeEmpty
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotContain
import io.kotest.matchers.string.shouldStartWith
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.slf4j.LoggerFactory
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

class KesselhausCalendarScraperTest {
    private val clock = Clock.fixed(Instant.parse("2026-10-08T08:00:00Z"), ZoneId.of("Europe/Berlin"))
    private val url = "https://www.kesselhaus.net/de/calendar"
    private val dotaHtml = "kesselhaus/kesselhaus-event-dota.html"
    private val calendar = fixtureDocument("kesselhaus/kesselhaus-calendar.html", url)
    private val kesselhaus = KesselhausCalendarScraper(KesselhausRoom.KESSELHAUS, clock)
    private val maschinenhaus = KesselhausCalendarScraper(KesselhausRoom.MASCHINENHAUS, clock)

    @Test
    fun `keeps each room's upcoming events and drops the other venues and the past months`() {
        val big = kesselhaus.scrape(calendar, url)
        val small = maschinenhaus.scrape(calendar, url)

        big shouldHaveSize 49
        small shouldHaveSize 38
        big.first().title shouldBe "Till Reiners' Happy Hour"
        big.first().eventDate shouldBe LocalDate.of(2026, 10, 8)
        big.last().title shouldBe "17 Hippies"
        small.first().title shouldBe "Nobel-Popel: \"Zebrastreifen\""
        (big.map { it.sourceId } intersect small.map { it.sourceId }.toSet()).shouldBeEmpty()
        big.all { it.sourceId.startsWith("kesselhaus:") } shouldBe true
        small.all { it.sourceId.startsWith("maschinenhaus:") } shouldBe true
    }

    @Test
    fun `reads a concert with its Berlin start, prices, ticket link and cover`() {
        val event = kesselhaus.scrape(calendar, url).last { it.title == "17 Hippies" }

        event.eventType shouldBe EventType.CONCERT.name
        event.eventDate shouldBe LocalDate.of(2026, 12, 30)
        event.startTime shouldBe LocalTime.of(20, 30)
        event.sourceUrl shouldBe "https://www.kesselhaus.net/de/calendar/-OqkoMBienOKIwYBn5d_"
        event.sourceId shouldBe "kesselhaus:-OqkoMBienOKIwYBn5d_"
        event.ticketUrl.shouldNotBeNull() shouldStartWith "https://"
        event.pricePresale.shouldNotBeNull()
        event.imageUrl.shouldNotBeNull() shouldStartWith "https://firebasestorage.googleapis.com/"
        event.artists.map { it.name } shouldBe listOf("17 Hippies")
    }

    @ParameterizedTest
    @CsvSource(
        delimiter = '|',
        value = [
            "KESSELHAUS    | Young The Giant     | 35.20 |",
            "MASCHINENHAUS | Sylvan              | 33    | 38",
            "MASCHINENHAUS | Die Improvisionäre  |       | 18",
            "MASCHINENHAUS | SPH Music Masters   | 15    |",
            "KESSELHAUS    | Oathbreaker         | 39.90 |",
            "KESSELHAUS    | Ivo der Bandit      | 36.99 |",
            "KESSELHAUS    | Unter meinem Bett   | 26    |",
            "KESSELHAUS    | Keimzeit            | 35    | 45",
            "MASCHINENHAUS | PARATAXE Symposium  |       | 5",
            "KESSELHAUS    | 17 Hippies          | 35    |"
        ]
    )
    fun `reads a ticket's price from its label when the amount is empty`(
        room: KesselhausRoom,
        title: String,
        presale: BigDecimal?,
        boxOffice: BigDecimal?
    ) {
        val event = KesselhausCalendarScraper(room, clock).scrape(calendar, url).first { it.title.startsWith(title) }

        event.pricePresale shouldBe presale
        event.priceBoxOffice shouldBe boxOffice
    }

    @Test
    fun `reads no price from a label that names a new date`() {
        val tickets = """[{"alt":"Verlegt auf 17.8.2027","type":"/categories//pos//subs//ticket"}]"""
        val event = scrapeOne(title = "Manolito Simonet y su Trabuco", subtitle = "", tickets = tickets)

        event.pricePresale.shouldBeNull()
        event.priceBoxOffice.shouldBeNull()
    }

    @Test
    fun `reads a month's first card past its separator, and types a party-tagged concert as a party`() {
        val events = kesselhaus.scrape(calendar, url)

        events.first { it.title == "Zsá Zsá" }.eventType shouldBe EventType.CONCERT.name
        val birthday = events.first { it.title.startsWith("Thomas Lizzara") }
        birthday.eventType shouldBe EventType.PARTY.name
        birthday.artists.shouldBeEmpty()
    }

    @Test
    fun `marks a move and keeps the note that names the new venue as the status note only (#5553)`() {
        val event = kesselhaus.scrape(calendar, url).first { it.title == "Ruel" }

        event.status shouldBe "RELOCATED"
        event.statusNote shouldBe "wird ins Hole 44 verlegt"
        event.subtitle.shouldBeNull()
    }

    @Test
    fun `keeps a strapline that announces no move beside a postponed mark (event 7145)`() {
        val strapline = "Geschichten die wir niemanden erzählen"
        val page = calendarPage(Card("moe", "moé", strapline, venue = "maschinenhaus", notes = listOf("postponed")))

        maschinenhaus.scrape(Jsoup.parse(page, url), url).single().subtitle shouldBe strapline
    }

    @Test
    fun `keeps the move note as the subtitle of a show that moved into this room (#5553)`() {
        val note = "Die Show wird vom Huxleys ins Kesselhaus verlegt"
        val page = calendarPage(Card("arrived", "Ruel", note, notes = listOf("relocated")))

        kesselhaus.scrape(Jsoup.parse(page, url), url).single().run {
            subtitle shouldBe note
            statusNote shouldBe note
        }
    }

    @Test
    fun `bills the support acts a subtitle lists after a plus`() {
        // Event 7055.
        val event = scrapeOne(title = "President", subtitle = "+ Dreamwake + Vianova")

        event.artists.map { it.name to it.role } shouldBe
            listOf(
                "President" to ArtistRole.HEADLINER,
                "Dreamwake" to ArtistRole.SUPPORT,
                "Vianova" to ArtistRole.SUPPORT
            )
    }

    @Test
    fun `bills a tribute band whose name holds an ampersand as one act`() {
        // Event 15479 on production: the Queen tribute band at Maschinenhaus.
        val tribute = scrapeOne(title = "Queen - Thunderbolt & Lightning", subtitle = "Invite You To A Night At The Maschinenhaus")
        tribute.artists.map { it.name to it.role } shouldBe listOf("Thunderbolt & Lightning" to ArtistRole.HEADLINER)

        val withSupport = scrapeOne(title = "Queen - Thunderbolt & Lightning", subtitle = "+ Vianova")
        withSupport.artists.map { it.name to it.role } shouldBe
            listOf("Thunderbolt & Lightning" to ArtistRole.HEADLINER, "Vianova" to ArtistRole.SUPPORT)

        // A longer head is a band billed with its members (#3637), and a co-bill without a dash still splits.
        scrapeOne(title = "BAD COMPANY LEGACY – Dave Colwell & Robert Hart", subtitle = "").artists.map { it.name } shouldBe
            listOf("BAD COMPANY LEGACY", "Dave Colwell", "Robert Hart")
        scrapeOne(title = "Motörblast & Nitrogods", subtitle = "").artists.map { it.name } shouldBe listOf("Motörblast", "Nitrogods")
    }

    @Test
    fun `takes a support act from the subtitle`() {
        val events = kesselhaus.scrape(calendar, url) + maschinenhaus.scrape(calendar, url)
        val withSupport = events.filter { it.subtitle?.startsWith("Support:") == true }

        withSupport.shouldNotBeEmpty()
        withSupport.forEach { event -> event.artists.any { it.role == ArtistRole.SUPPORT } shouldBe true }
    }

    @Test
    fun `bills no programme name, and bills the acts a tribute's subtitle lists after mit`() {
        val events = kesselhaus.scrape(calendar, url)

        events.first { it.title == "41. Berliner Jazztreff" }.artists.shouldBeEmpty()
        events.first { it.title == "Weihnachtssingen im Kiez" }.artists.shouldBeEmpty()
        val tribute = events.first { it.title.startsWith("Tribute concert: In memory of Lemmy") }
        tribute.artists.map { it.name to it.role } shouldBe listOf("Motörblast" to ArtistRole.HEADLINER, "Nitrogods" to ArtistRole.HEADLINER)
    }

    @Test
    fun `types a ceilidh a concert and bills the band its subtitle names`() {
        // Event 13141 on production: the calendar files it under Tanz.
        val ceilidhs = (kesselhaus.scrape(calendar, url) + maschinenhaus.scrape(calendar, url)).filter { it.title == "The Berlin Ceilidh" }

        ceilidhs.shouldNotBeEmpty()
        ceilidhs.forEach { ceilidh ->
            ceilidh.eventType shouldBe EventType.CONCERT.name
            ceilidh.artists.map { it.name to it.role } shouldBe listOf("Nightlark" to ArtistRole.HEADLINER)
        }
    }

    @Test
    fun `leaves a festival's subtitle line-up and a named act's mit guest unbilled`() {
        // Both events are past at the fixture's capture, so the clock goes back to the window's first month.
        val august = Clock.fixed(Instant.parse("2026-08-01T08:00:00Z"), ZoneId.of("Europe/Berlin"))
        val events = KesselhausRoom.entries.flatMap { KesselhausCalendarScraper(it, august).scrape(calendar, url) }

        events.first { it.title == "The Sound of Courage - Das Festival" }.artists.shouldBeEmpty()
        events.first { it.title.startsWith("Dying Phoenix") }.artists.map { it.name } shouldBe listOf("Dying Phoenix")
    }

    @ParameterizedTest
    @CsvSource(
        delimiter = '|',
        value = [
            "' Jonathan Blues Band & Gäste' | Jonathan Blues Band",
            "Jonathan Blues Band und Gäste | Jonathan Blues Band",
            "Jonathan Blues Band & Gaeste | Jonathan Blues Band",
            "JONATHAN BLUES BAND & GÄSTE | JONATHAN BLUES BAND",
            "jonathan blues band UND gäste | jonathan blues band",
            "Jonathan Blues Band & Friends | Jonathan Blues Band",
            "The Original Prenzlauer Berg Rhythm and Blues Revival Band & Gäste | The Original Prenzlauer Berg Rhythm and Blues Revival Band",
            "Ina & The Blue Notes & Friends | Ina & The Blue Notes"
        ]
    )
    fun `bills the one act a programme's subtitle names before its guests`(
        subtitle: String,
        act: String
    ) {
        val event = scrapeOne(title = "30. Traditioneller Neujahrs-Blues", subtitle = subtitle)

        event.artists.map { it.name to it.role } shouldBe listOf(act to ArtistRole.HEADLINER)
    }

    @ParameterizedTest
    @CsvSource(
        delimiter = '|',
        value = [
            "Kein Zurück Tour",
            "Berliner Jazztreff – Treffpunkt für die junge Jazzszene",
            "Gäste",
            "& Friends",
            "Jonathan Blues Band & Gästeliste"
        ]
    )
    fun `bills nothing from a tour or tagline subtitle under a programme name`(subtitle: String) {
        scrapeOne(title = "30. Traditioneller Neujahrs-Blues", subtitle = subtitle).artists.shouldBeEmpty()
    }

    @ParameterizedTest
    @CsvSource(
        delimiter = '|',
        value = [
            "The Hamburg Blues Band & Friends | feat. Chris Farlowe",
            "Happy Dog Brown | Tim Kutschfreund & Friends",
            "Jonathan Blues Band | Jonathan Blues Band & Gäste"
        ]
    )
    fun `keeps the bill of a title that names an act`(
        title: String,
        subtitle: String
    ) {
        val event = scrapeOne(title = title, subtitle = subtitle)

        event.artists.shouldNotBeEmpty()
        event.artists shouldBe buildArtistsForEventType(stripFriendsTail(title), subtitle, EventType.CONCERT.name)
    }

    @ParameterizedTest
    @CsvSource(
        delimiter = '|',
        value = [
            "NEELIX & Friends Showcase Berlin | NEELIX",
            "KomaCasper & Friends Forever Tour | KomaCasper",
            "Ina & The Blue Notes and Friends | Ina & The Blue Notes",
            "' Dr. Motte und friends ' | Dr. Motte",
            "The Original Prenzlauer Berg Rhythm and Blues Revival Sound System & Friends Night | " +
                "The Original Prenzlauer Berg Rhythm and Blues Revival Sound System"
        ]
    )
    fun `bills the act a party's and-friends title names as its headliner (#6852)`(
        title: String,
        act: String
    ) {
        // The card of event 12814 on production, a party filed under Party and tagged party and international.
        val card = Card("-P5WGXHj4YHDm7_qI95H", title, "", category = "Party", topics = listOf("party", "international"))

        EventStatus.entries.forEach { status ->
            val notes = listOfNotNull(status.name.lowercase().takeUnless { status == EventStatus.SCHEDULED })
            val event = kesselhaus.scrape(Jsoup.parse(calendarPage(card.copy(notes = notes)), url), url).single()

            event.eventType shouldBe EventType.PARTY.name
            event.artists.map { it.name to it.role } shouldBe listOf(act to ArtistRole.HEADLINER)
        }
    }

    @ParameterizedTest
    @CsvSource(
        delimiter = '|',
        value = [
            "AVAION",
            "Ständige Vertretung",
            "Still Friends",
            "& Friends Night",
            "Thomas Lizzara & Friendship Rave",
            "Thomas Lizzara's Birthday @ Kesselhaus Berlin"
        ]
    )
    fun `bills nothing from a party title without an and-friends head`(title: String) {
        val page = calendarPage(Card("party", title, "", category = "Party", topics = listOf("party")))

        kesselhaus
            .scrape(Jsoup.parse(page, url), url)
            .single()
            .artists
            .shouldBeEmpty()
    }

    @ParameterizedTest
    @CsvSource(
        delimiter = '|',
        value = [
            "Boris Grebenshchikov und die Band Aquarium | Boris Grebenshchikov | Aquarium",
            "Ina Müller & ihre Band Die Blauen Jungs | Ina Müller | Die Blauen Jungs",
            "Jack Kays and his Band The Nightcrawlers | Jack Kays | The Nightcrawlers",
            "Konstantin Alexandrowitsch Wecker-Grebenshchikov Junior und seine Band Das Sehr Lange Orchester der Kulturbrauerei | " +
                "Konstantin Alexandrowitsch Wecker-Grebenshchikov Junior | Das Sehr Lange Orchester der Kulturbrauerei"
        ]
    )
    fun `types a party-filed night a concert when its title names a singer and his band, and bills both (#6881)`(
        title: String,
        act: String,
        band: String
    ) {
        // The card of event 17754 on the calendar of 2026-12-18: filed under Party, tagged party only.
        val card = Card("-P8UuoPRNENqDXhL8CMn", title, "", category = "Party", topics = listOf("party"))

        EventStatus.entries.forEach { status ->
            val notes = listOfNotNull(status.name.lowercase().takeUnless { status == EventStatus.SCHEDULED })
            val event = kesselhaus.scrape(Jsoup.parse(calendarPage(card.copy(notes = notes)), url), url).single()

            event.eventType shouldBe EventType.CONCERT.name
            event.artists.map { it.name to it.role } shouldBe listOf(act to ArtistRole.HEADLINER, band to ArtistRole.HEADLINER)
        }
    }

    @Test
    fun `keeps a concert-filed band night a concert though the venue tags it party`() {
        val card = Card("e1", "Boris Grebenshchikov und die Band Aquarium", "", topics = listOf("party"))

        val event = kesselhaus.scrape(Jsoup.parse(calendarPage(card), url), url).single()

        event.eventType shouldBe EventType.CONCERT.name
        event.artists.map { it.name } shouldBe listOf("Boris Grebenshchikov", "Aquarium")
    }

    @ParameterizedTest
    @CsvSource(
        delimiter = '|',
        value = [
            "Party | Matze Rossi & Band | PARTY",
            "Party | Ann & the Band Night | PARTY",
            "Party | Die Band der Woche | PARTY",
            "Theater | Der Hauptmann und seine Band Kapelle | SHOW"
        ]
    )
    fun `keeps the venue's type when the title names no band after the singer`(
        category: String,
        title: String,
        type: String
    ) {
        val card = Card("e1", title, "", category = category, topics = listOf("party"))

        kesselhaus
            .scrape(Jsoup.parse(calendarPage(card), url), url)
            .single()
            .eventType shouldBe type
    }

    @Test
    fun `steps to the window after the last month shown and stops after an empty one`() {
        kesselhaus.nextPage(calendar, url) shouldBe "https://www.kesselhaus.net/de/calendar?part=2027-03"
        val last = fixtureDocument("kesselhaus/kesselhaus-calendar-2027-10.html", "$url?part=2027-10")
        kesselhaus.nextPage(last, "$url?part=2027-10") shouldBe "https://www.kesselhaus.net/de/calendar?part=2027-11"
        kesselhaus.scrape(last, "$url?part=2027-10").single().title shouldBe "Manolito Simonet y su Trabuco"
        kesselhaus.nextPage(Jsoup.parse("<html><body></body></html>", url), url).shouldBeNull()
    }

    @Test
    fun `adds the text and the full-size image from the event's own page`() {
        val event = kesselhaus.scrape(calendar, url).first()
        val page = fixtureDocument("kesselhaus/kesselhaus-event-dota.html", event.sourceUrl)
        val dota = event.copy(sourceUrl = "https://www.kesselhaus.net/de/calendar/-Ors0wnvA9pHewc90PM4")

        val enriched = kesselhaus.enrich(dota, page).shouldNotBeNull()

        enriched.description.shouldNotBeNull() shouldStartWith "Dota ist wieder da, mit neuen Songs"
        enriched.imageUrl.shouldNotBeNull() shouldStartWith "https://firebasestorage.googleapis.com/"
    }

    @Test
    fun `reads the promoter a Website link names, and not an act's own site`() {
        // Event 7077: the page links "Website Landstreicher Konzerte", the promoter's site.
        val event =
            kesselhaus.scrape(calendar, url).first().copy(
                sourceUrl = "https://www.kesselhaus.net/de/calendar/-Ors0wnvA9pHewc90PM4",
                artists = listOf(ScrapedArtist(name = "Motörblast", role = ArtistRole.HEADLINER))
            )

        fun promotersFor(linkTitle: String) =
            kesselhaus
                .enrich(event, Jsoup.parse(fixtureText(dotaHtml).replace("&q;title&q;:&q;Facebook Event&q;", "&q;title&q;:&q;$linkTitle&q;"), url))
                .shouldNotBeNull()
                .promoters

        promotersFor("Website Landstreicher Konzerte") shouldBe event.promoters + "Landstreicher Konzerte"
        promotersFor("Website Motoerblast") shouldBe event.promoters
        promotersFor("Facebook Event") shouldBe event.promoters
    }

    @Test
    fun `bills a Tribute to night's acts from its subtitle, and credits no promoter for their own sites`() {
        // Event 7086 on production: the page links "Website Nitrogods" and "Website Motoerblast", the billed acts' sites (#6245).
        val tribute =
            scrapeOne(title = "Tribute to Motörhead ", subtitle = "mit Motörblast & Nitrogods")
                .copy(sourceUrl = "https://www.kesselhaus.net/de/calendar/-Ors0wnvA9pHewc90PM4")

        tribute.artists.map { it.name to it.role } shouldBe listOf("Motörblast" to ArtistRole.HEADLINER, "Nitrogods" to ArtistRole.HEADLINER)
        listOf("Website Nitrogods", "Website Motoerblast").forEach { link ->
            val page = Jsoup.parse(fixtureText(dotaHtml).replace("&q;title&q;:&q;Facebook Event&q;", "&q;title&q;:&q;$link&q;"), url)
            kesselhaus
                .enrich(tribute, page)
                .shouldNotBeNull()
                .promoters
                .shouldBeEmpty()
        }
        scrapeOne(title = "Tribute to Motörhead", subtitle = "").artists.shouldBeEmpty()
    }

    @Test
    fun `types an untyped night a party when its own text names one`() {
        val event = kesselhaus.scrape(calendar, url).first()
        val html = fixtureText(dotaHtml).replace("Dota ist wieder da, mit neuen Songs", "Die erste Daytime Workout Party in Berlin")
        val page = Jsoup.parse(html, event.sourceUrl)
        val night = event.copy(sourceUrl = "https://www.kesselhaus.net/de/calendar/-Ors0wnvA9pHewc90PM4")

        kesselhaus.enrich(night.copy(eventType = EventType.OTHER.name), page).shouldNotBeNull().eventType shouldBe EventType.PARTY.name
        kesselhaus.enrich(night.copy(eventType = EventType.CONCERT.name), page).shouldNotBeNull().eventType shouldBe EventType.CONCERT.name
    }

    @Test
    fun `strips the CMS markup and the sponsor heading, and reads the doors time the text states`() {
        val event = kesselhaus.scrape(calendar, url).first { it.title == "Seksendört - Live 2026" }
        val page = fixtureDocument("kesselhaus/kesselhaus-event-seksendort.html", event.sourceUrl)

        val enriched = kesselhaus.enrich(event, page).shouldNotBeNull()

        val text = enriched.description.shouldNotBeNull()
        text shouldStartWith "Einlass: 20:00 Uhr | Beginn: 21:00 Uhr"
        text shouldNotContain "<"
        text shouldNotContain "####"
        text shouldNotContain "Präsentiert von"
        enriched.startTime shouldBe LocalTime.of(21, 0)
        enriched.doorsTime shouldBe LocalTime.of(20, 0)
    }

    @Test
    fun `returns nothing for a page without the transfer state`() {
        kesselhaus.scrape(Jsoup.parse("<html><body></body></html>", url), url).shouldBeEmpty()
    }

    @ParameterizedTest
    @CsvSource("kesselhaus, KESSELHAUS", "maschinenhaus, MASCHINENHAUS")
    fun `drops a gala whose ticket button admits invited guests only, and keeps the public night beside it`(
        venue: String,
        room: KesselhausRoom
    ) {
        // Verbatim from "Most Wanted: Music", 2026-11-03 (#4422).
        val label = """{"pretitle":"Ticket Button","title":"Eintritt nur für geladene Gäste","icon":"smart_button"}"""
        val invitation = """[{"alt":"Eintritt nur für geladene Gäste","label":$label,"type":"/categories//pos//subs//ticket"}]"""
        val page =
            calendarPage(
                Card("gala", "Most Wanted: Music", "listen to berlin-Award", invitation, venue),
                Card("public", "17 Hippies", "", """[{"A":"35","type":"/categories//pos//subs//ticket"}]""", venue)
            )

        val events = KesselhausCalendarScraper(room, clock).scrape(Jsoup.parse(page, url), url)

        events.map { it.title } shouldBe listOf("17 Hippies")
    }

    @Test
    fun `drops a night whose subtitle says it is private, but keeps a play titled Geschlossene Gesellschaft`() {
        val page =
            calendarPage(
                Card("private", "Firmenfeier", "Geschlossene Gesellschaft"),
                Card("play", "Geschlossene Gesellschaft", "von Jean-Paul Sartre")
            )

        kesselhaus.scrape(Jsoup.parse(page, url), url).map { it.subtitle } shouldBe listOf("von Jean-Paul Sartre")
    }

    @Test
    fun `takes a genre from the topics of a concert or a festival, never of a reading`() {
        // Event 13352, a book premiere at Maschinenhaus tagged `spoken-word, world, international, highlights` (#4832).
        val topics = listOf("spoken-word", "world", "international", "highlights")
        val page =
            calendarPage(
                Card("reading", "Christina von Braun", "Buchpremiere", category = "Lesung", topics = topics),
                Card("concert", "17 Hippies", "", topics = listOf("concerts", "world", "international")),
                Card("festival", "Global Sounds Festival", "", category = "Festival", topics = listOf("world", "blues"))
            )

        val events = kesselhaus.scrape(Jsoup.parse(page, url), url).associateBy { it.title }

        events.getValue("Christina von Braun").eventType shouldBe EventType.READING.name
        events.getValue("Christina von Braun").genre.shouldBeNull()
        events.getValue("17 Hippies").genre shouldBe "World"
        events.getValue("Global Sounds Festival").eventType shouldBe EventType.FESTIVAL.name
        events.getValue("Global Sounds Festival").genre shouldBe "World, Blues"
    }

    @Test
    fun `types a spoken-word talk filed under Weitere a reading (event 15052)`() {
        val page =
            calendarPage(
                Card("talk", "Christoph Strasser", "Multimedia Vortrag", venue = "maschinenhaus", category = "Weitere", topics = listOf("spoken-word")),
                Card("other", "Hausflohmarkt", "", venue = "maschinenhaus", category = "Weitere", topics = emptyList())
            )

        val events = maschinenhaus.scrape(Jsoup.parse(page, url), url).associateBy { it.title }

        events.getValue("Christoph Strasser").eventType shouldBe EventType.READING.name
        events.getValue("Hausflohmarkt").eventType shouldBe EventType.OTHER.name
    }

    @Test
    fun `types a night filed under Spoken Word a reading (event 21189)`() {
        val page = calendarPage(Card("talk", "Alles wird gut", "", venue = "maschinenhaus", category = "Spoken Word", topics = emptyList()))

        maschinenhaus.scrape(Jsoup.parse(page, url), url).single().eventType shouldBe EventType.READING.name
    }

    @Test
    fun `types a musical filed under Weitere a show (event 15290)`() {
        val title = "Mein Freund Arthur - Das Electronic Dance Musical"
        val page = calendarPage(Card("musical", title, "", venue = "maschinenhaus", category = "Weitere", topics = emptyList()))

        maschinenhaus.scrape(Jsoup.parse(page, url), url).single().eventType shouldBe EventType.SHOW.name
    }

    @Test
    fun `marks a postponed show on the date it left and keeps the row it moved to (#5099, #5553)`() {
        // Verbatim subtitle of RE6CE, calendar id -P3jNNUJlKQBoQEIt5tm. Every card here is dated 2027-01-09.
        val left = "Die Show wird vom 09.01.27 auf den 27.05.27 verschoben!"
        val arrived = "Die Show wird vom 25.11.26 auf den 09.01.27 verschoben!"
        val page =
            calendarPage(
                Card("left", "RE6CE", left, venue = "maschinenhaus", notes = listOf("postponed")),
                Card("arrived", "RE6CE Zusatz", arrived, venue = "maschinenhaus", notes = listOf("postponed"))
            )

        val events = maschinenhaus.scrape(Jsoup.parse(page, url), url).associateBy { it.title }

        events.getValue("RE6CE").run {
            status shouldBe EventStatus.POSTPONED.name
            statusNote shouldBe left
            subtitle.shouldBeNull()
            resolvePostponement(status, listOfNotNull(statusNote, subtitle), eventDate) shouldBe EventStatus.POSTPONED.name
        }
        events.getValue("RE6CE Zusatz").run {
            statusNote shouldBe arrived
            subtitle shouldBe arrived
            resolvePostponement(status, listOfNotNull(statusNote, subtitle), eventDate) shouldBe EventStatus.SCHEDULED.name
        }
    }

    /** One concert card on a calendar page of its own, with the transfer state the CMS writes, `&`-escaped as `&a;`. */
    private fun scrapeOne(
        title: String,
        subtitle: String,
        tickets: String = "[]"
    ) = kesselhaus
        .scrape(Jsoup.parse(calendarPage(Card("e1", title, subtitle, tickets)), url), url)
        .single()

    @Test
    fun `reads the calendar's events from its month queries since the 2026-12-25 layout (#7375)`() {
        val today = Clock.fixed(Instant.parse("2026-12-26T08:00:00Z"), ZoneId.of("Europe/Berlin"))
        val page = fixtureDocument("kesselhaus/kesselhaus-calendar-2026-12.html", url)

        val big = KesselhausCalendarScraper(KesselhausRoom.KESSELHAUS, today).scrape(page, url)
        val small = KesselhausCalendarScraper(KesselhausRoom.MASCHINENHAUS, today).scrape(page, url)

        big shouldHaveSize 15
        small shouldHaveSize 10
        big.first().title.trim() shouldBe "Tribute to Motörhead"
        small.first().title shouldBe "Yaşlı Amca"
        val ogan = big.single { it.title == "Orden Ogan" }
        ogan.sourceId shouldBe "kesselhaus:-OglEjFLhykTpmEqlg5j"
        ogan.eventDate shouldBe LocalDate.of(2027, 1, 12)
        ogan.subtitle shouldBe "\"TOUR OF THE GRAVE 2027\""
        ogan.eventType shouldBe EventType.CONCERT.name
        big.single { it.title.startsWith("Frohes Altes Neues") }.soldOut shouldBe true
    }

    @Test
    fun `steps a three-month window two months past its last one (#7375)`() {
        val page = fixtureDocument("kesselhaus/kesselhaus-calendar-2026-12.html", url)

        kesselhaus.nextPage(page, url) shouldBe "https://www.kesselhaus.net/de/calendar?part=2027-03"
    }

    @Test
    fun `takes the prices and the ticket link from the event's own page (#7375)`() {
        val event = scrapeOne(title = "Orden Ogan", subtitle = "").copy(sourceUrl = "$url/-OglEjFLhykTpmEqlg5j", ticketUrl = null, pricePresale = null)
        val page = fixtureDocument("kesselhaus/kesselhaus-event-orden-ogan.html", event.sourceUrl)

        val read = kesselhaus.readKesselhausEventPage(event, page).shouldNotBeNull()

        read.closedToPublic shouldBe false
        read.event.pricePresale shouldBe BigDecimal("49.85")
        read.event.ticketUrl.shouldNotBeNull() shouldStartWith "https://www.eventim.de/"
    }

    @Test
    fun `marks a gala closed to the public from its own page's ticket button (#4422, #7375)`() {
        val event = scrapeOne(title = "Most Wanted: Music", subtitle = "").copy(sourceUrl = "$url/-P43SLzoIZLz7dSwgTF8")
        val page = fixtureDocument("kesselhaus/kesselhaus-event-most-wanted.html", event.sourceUrl)

        kesselhaus.readKesselhausEventPage(event, page).shouldNotBeNull().closedToPublic shouldBe true
    }

    @Test
    fun `warns when the page shows cards and its transfer state holds none of them`() {
        val page =
            """
            |<div class="item" data-id="a" data-use="default" data-part="2027-01"></div>
            |<script id="serverApp-state" type="application/json">{"s:/menues//kessel/copy/current":{}}</script>
            """.trimMargin()
        val log = LoggerFactory.getLogger(KesselhausCalendarScraper::class.java) as Logger
        val appender = ListAppender<ILoggingEvent>().apply { start() }
        log.addAppender(appender)
        try {
            kesselhaus.scrape(Jsoup.parse(page, url), url).shouldBeEmpty()
        } finally {
            log.detachAppender(appender)
        }

        appender.list.single { it.level == Level.WARN }.formattedMessage shouldBe
            "Kesselhaus calendar shows 1 card(s) and its transfer state holds none of them, so the page layout changed"
    }

    private data class Card(
        val id: String,
        val title: String,
        val subtitle: String,
        val tickets: String = "[]",
        val venue: String = "kesselhaus",
        val category: String = "Konzert",
        val topics: List<String> = listOf("concerts"),
        val notes: List<String> = emptyList()
    )

    private fun calendarPage(vararg cards: Card): String {
        val documents =
            cards.joinToString(",") { card ->
                val topics = card.topics.joinToString(",", "[", "]") { "\"/categories//event-topics//subs//$it\"" }
                val notes = card.notes.joinToString(",", "[", "]") { "\"/categories//event-notes//subs//$it\"" }
                val base = """{"venue":"/venues//${card.venue}","start":"2027-01-09T19:00:00.000Z","topics":$topics,"notes":$notes,"tickets":${card.tickets}}"""
                val text = """{"title":"${card.title}","subtitle":"${card.subtitle}"}"""
                """"store.x.doc:/events//${card.id}/meta:base/1":$base,"store.x.doc:/events//${card.id}/meta:de/1":$text"""
            }
        val escaped = "{$documents}".replace("&", "&a;").replace("\"", "&q;")
        val items =
            cards.joinToString("\n") {
                """<div class="item" data-id="${it.id}" data-use="default" data-part="2027-01"><span class="category">${it.category}</span></div>"""
            }
        return """
            |$items
            |<script id="serverApp-state" type="application/json">$escaped</script>
            """.trimMargin()
    }

    @Test
    fun `marks the Kinder category for children and keeps it a show`() {
        val events = kesselhaus.scrape(calendar, url) + maschinenhaus.scrape(calendar, url)
        val marked = events.filter { it.isForChildren }

        marked.map { it.title } shouldBe
            listOf(
                "Eule findet den Beat",
                "Nobel-Popel: \"Zebrastreifen\"",
                "Nobel-Popel: \"Nopo’s Schatzkiste\"",
                "Nobel-Popel: \"Trixis Weihnachtstraum – eine Zauberwaldgeschichte\""
            )
        marked.map { it.eventType }.distinct() shouldBe listOf(EventType.SHOW.name)
        events.filter { it.eventType != EventType.SHOW.name }.none { it.isForChildren } shouldBe true
    }
}
