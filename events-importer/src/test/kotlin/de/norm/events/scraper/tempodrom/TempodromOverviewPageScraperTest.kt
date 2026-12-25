package de.norm.events.scraper.tempodrom

import de.norm.events.event.ArtistRole
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldStartWith
import org.jsoup.Jsoup
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalTime

/**
 * Uses a real snapshot of the programme page, whose JSON-LD carries the venue's entire programme.
 * Several assertions exist because the machine-readable fields do *not* match the display formats
 * the shared helpers expect — a timestamp carries seconds and a price carries no currency sign —
 * which is exactly what a first pass got wrong.
 */
class TempodromOverviewPageScraperTest {
    private val scraper = TempodromOverviewPageScraper()
    private val baseUrl = "https://www.tempodrom.de/programm-und-tickets/"
    private lateinit var events: List<ScrapedEvent>

    @BeforeEach
    fun setUp() {
        events = scraper.scrape(fixtureDocument("tempodrom/tempodrom-programme.html", baseUrl))
    }

    private fun event(idSuffix: String): ScrapedEvent = events.first { it.sourceId == "tempodrom:$idSuffix" }

    @Test
    fun `extracts the whole programme from one JSON-LD block`() {
        // 145 objects, less the snooker and the esports fixture.
        events shouldHaveSize 143
        events.map { it.sourceId }.distinct() shouldHaveSize 143
    }

    @Test
    fun `types a night whose format line says comedy as COMEDY and keeps the performer`() {
        val polak = event("oliver_polak_2026-11-28_20")
        polak.subtitle shouldBe "COMEDY - Clubtour 2026"
        polak.eventType shouldBe "COMEDY"
        polak.artists.map { it.name } shouldContainExactly listOf("Oliver Polak")

        event("gazelle_2026-10-23_20").eventType shouldBe "COMEDY"
        event("dr-pop_2027-11-12_20").eventType shouldBe "COMEDY"
    }

    @Test
    fun `marks a CONCERT as the fallback a comedian headliner may retype, and a cued night not`() {
        event("baby_keem_2026-09-01_20").typeIsFallback shouldBe true
        event("oliver_polak_2026-11-28_20").typeIsFallback shouldBe false
    }

    @Test
    fun `parses every field of a dated concert`() {
        val babyKeem = event("baby_keem_2026-09-01_20")
        babyKeem.title shouldBe "Baby Keem"
        // The venue's `description` is the tour name, not a blurb.
        babyKeem.subtitle shouldBe "The Ca\$ino Tour"
        babyKeem.eventType shouldBe "CONCERT"
        babyKeem.eventDate shouldBe LocalDate.of(2026, 9, 1)
        // `startDate` is "2026-09-01T20:30:00" — seconds and all.
        babyKeem.startTime shouldBe LocalTime.of(20, 30)
        babyKeem.doorsTime shouldBe LocalTime.of(18, 30)
        // `endDate: "2026-09-01"` repeats the start date without a time, which says nothing.
        babyKeem.endDate.shouldBeNull()
        babyKeem.endTime.shouldBeNull()
        babyKeem.status shouldBe "SCHEDULED"
        babyKeem.soldOut shouldBe false
        babyKeem.sourceUrl shouldStartWith "https://www.tempodrom.de/event/"
        babyKeem.imageUrl.shouldNotBeNull() shouldStartWith "https://www.tempodrom.de/"
        babyKeem.artists shouldContainExactly listOf(ScrapedArtist("Baby Keem", ArtistRole.HEADLINER, titleDerived = true))
    }

    @Test
    fun `reads a price that carries no currency sign`() {
        // `offers.lowPrice` is the bare string "65.00"; the shared display-price parser needs a €.
        val babyKeem = event("baby_keem_2026-09-01_20")
        babyKeem.pricePresale shouldBe BigDecimal("65.00")
        babyKeem.priceNote shouldBe "65.00 – 70.75 EUR"
    }

    @Test
    fun `keeps the offer's range in the note so the low price is not read as the price`() {
        val ranged = events.filter { it.priceNote != null }
        ranged shouldHaveSize 66
        ranged.all { it.pricePresale != null } shouldBe true
    }

    @Test
    fun `parses times for every event that states one`() {
        // Five multi-day runs publish a date-only `startDate` and so have no clock time at all.
        events.count { it.startTime != null } shouldBe 140
        events.count { it.doorsTime != null } shouldBe 140
    }

    @Test
    fun `stores a multi-day run from its opening day to its closing day`() {
        val congress = event("berlin_salsacongress_2026_2026-08-27_2026-08-30_00")
        congress.eventDate shouldBe LocalDate.of(2026, 8, 27)
        // A date-only start carries no time; the date-only `endDate` is the run's last day (ADR-029).
        congress.startTime.shouldBeNull()
        congress.endDate shouldBe LocalDate.of(2026, 8, 30)
        congress.endTime.shouldBeNull()
        congress.subtitle shouldBe "Jungle Vibes Edition"
    }

    @Test
    fun `maps the schema-org status and availability vocabulary`() {
        events.count { it.status == "CANCELLED" } shouldBe 3
        events.count { it.soldOut } shouldBe 2
        events.none { it.soldOut && it.status == "CANCELLED" } shouldBe true
    }

    @Test
    fun `resolves a date for every event`() {
        events.none { it.eventDate == LocalDate.MIN } shouldBe true
        events.all { it.imageUrl != null } shouldBe true
    }

    @Test
    fun `derives the headliner from the title, not the placeholder performer`() {
        // `performer.name` is a copy of the event name on all 145 events, so it names no act. Three
        // of the rest are score concerts (`The Witcher in Concert`), which bill no act (#1829), and
        // three are the Roncalli gala with an orchestra, a show (#2833). Holiday on Ice and
        // "Eiskönigin 1 & 2" are ice shows, which bill no act in the title. `Die Nacht der Musicals`
        // is a gala named for its night (#3160), and `Berlin Salsacongress 2026` a congress named for its year (#3212).
        // Six productions bill no act from the title (#3162), and neither do the two Wahnsinn shows of Wolfgang Petry's songs (#4341)
        // nor the three nights of `BEAT IT!`, a show of Michael Jackson's.
        events.count { it.artists.isNotEmpty() } shouldBe 120
        events.flatMap { it.artists }.all { it.role == ArtistRole.HEADLINER } shouldBe true
    }

    @Test
    fun `types the Roncalli gala with an orchestra as SHOW and bills no artist`() {
        // A circus gala the Deutsches Symphonie-Orchester accompanies, not an orchestral concert (#2833).
        val gala = event("roncalli_und_deutsches_symphonie-orchester_berlin_2026-12-31_19")
        gala.eventType shouldBe "SHOW"
        gala.artists.shouldBeEmpty()
    }

    @Test
    fun `types an ice show as SHOW and mints no artist from its title`() {
        val holidayOnIce = event("holiday_on_ice_2027-02-26_2027-03-14_00")
        holidayOnIce.eventType shouldBe "SHOW"
        holidayOnIce.typeIsFallback shouldBe false
        holidayOnIce.artists.shouldBeEmpty()
    }

    // Event 21374 was a concert.
    @Test
    fun `types a true-crime night as a reading and bills its two hosts`() {
        val night = scrapeOne("Alexander Stevens & Jacqueline Belle", "TRUE CRIME 187 – Tödliche Gier")

        night.eventType shouldBe "READING"
        night.typeIsFallback shouldBe false
        night.artists.map { it.name } shouldContainExactly listOf("Alexander Stevens", "Jacqueline Belle")
    }

    @Test
    fun `types an ice show named only in the format line as SHOW`() {
        // "Eiskönigin 1 & 2" carries no ice cue in its title; its description reads "Musik-Show auf Eis".
        val eiskoenigin = event("eiskoenigin_1_und_2_2027-01-22_18")
        eiskoenigin.subtitle shouldBe "Musik-Show auf Eis"
        eiskoenigin.eventType shouldBe "SHOW"
        eiskoenigin.typeIsFallback shouldBe false
        eiskoenigin.artists.shouldBeEmpty()
    }

    @Test
    fun `types a production SHOW and bills no act from its title`() {
        // ELVIS / "Das Musical", "Die Originalproduktion …", "… Musicalgala …", "Das Tribute-Konzert …" (#3162).
        listOf(
            "elvis_2027-04-04_19",
            "das_phantom_der_oper_2027-01-21_20",
            "die_nacht_der_musicals_2027-03-17_20",
            "pop_divas-der_soundtrack_deines_lebens_2027-03-18_19",
            "drei_haselnuesse_fuer_aschenbroedel_2026-12-08_19"
        ).forEach { id ->
            val production = event(id)
            production.eventType shouldBe "SHOW"
            production.typeIsFallback shouldBe false
            production.artists.shouldBeEmpty()
        }
    }

    @Test
    fun `keeps an act whose tour line calls the music a musical`() {
        val klaws = event("alexander_klaws_2026-11-25_19")
        klaws.subtitle shouldBe "A VERY SPECIAL MUSICAL CHRISTMAS TOUR 2026"
        klaws.eventType shouldBe "CONCERT"
        klaws.artists.map { it.name } shouldContainExactly listOf("ALEXANDER KLAWS")
    }

    @Test
    fun `types a film-music night CONCERT and bills no act`() {
        val klassikRadio = event("klassik_radio_2026-11-08_19")
        klassikRadio.subtitle shouldBe "Live in Concert - Die Nacht der Filmmusik"
        klassikRadio.eventType shouldBe "CONCERT"
        klassikRadio.typeIsFallback shouldBe false
        klassikRadio.artists.shouldBeEmpty()

        val filmNight = scrapeOne("Die Nacht der Filmmusik 2027", "Live")
        filmNight.eventType shouldBe "CONCERT"
        filmNight.artists.shouldBeEmpty()
    }

    @Test
    fun `bills Mike + The Mechanics as one band (event 4249)`() {
        scrapeOne("Mike + The Mechanics", "Back on Track! 2027 Tour").artists shouldContainExactly
            listOf(ScrapedArtist("Mike + The Mechanics", ArtistRole.HEADLINER, titleDerived = true))
    }

    @Test
    fun `bills the orchestra an original film names and no act from the title`() {
        val film = scrapeOne("Drei Haselnüsse für Aschenbrödel", "Der Originalfilm mit dem Deutschen Filmorchester Babelsberg")

        film.eventType shouldBe "SHOW"
        film.artists shouldContainExactly listOf(ScrapedArtist("Deutsches Filmorchester Babelsberg", ArtistRole.HEADLINER))
    }

    @Test
    fun `types the Loriot programme SHOW and bills no act`() {
        val loriot = event("loriot_2027-02-14_14")
        loriot.eventType shouldBe "SHOW"
        loriot.artists.shouldBeEmpty()
    }

    @Test
    fun `types a dance congress a FESTIVAL and bills no act`() {
        event("berlin_salsacongress_2026_2026-08-27_2026-08-30_00").eventType shouldBe "FESTIVAL"

        val congress = scrapeOne("Berlin Salsacongress 2027", "Jungle Reloaded Edition")
        congress.eventType shouldBe "FESTIVAL"
        congress.artists.shouldBeEmpty()
    }

    @Test
    fun `types a live radio play SHOW and bills no act from its title`() {
        // Event 14998: typed CONCERT, billing "Bobby" and "Max: Geheime Mission auf dem Mond".
        val play = scrapeOne("Bobby &amp; Max: Geheime Mission auf dem Mond", "Live Hörspiel 2028")
        play.eventType shouldBe "SHOW"
        play.typeIsFallback shouldBe false
        play.artists.shouldBeEmpty()

        scrapeOne("Die drei Fragezeichen", "LIVE-HÖRSPIEL Tour").eventType shouldBe "SHOW"
    }

    @Test
    fun `types a guest-and-host talk READING and bills no act`() {
        val talk = scrapeOne("MISSVERSTEHEN SIE MICH RICHTIG - Robert Habeck zu Gast bei Maja Göpel", "Der Realist mit Restzweifel")

        talk.eventType shouldBe "READING"
        talk.artists.shouldBeEmpty()
    }

    @Test
    fun `bills the cast a mit line names instead of the title`() {
        val finale = scrapeOne("Das große Fun Facts Jahresfinale", "mit Marc-Uwe Kling, Sarah Bosetti uvm.")

        finale.artists.map { it.name } shouldContainExactly listOf("Marc-Uwe Kling", "Sarah Bosetti")
    }

    @Test
    fun `bills the band a tribute show names after performed by, not the show title`() {
        val nights = scraper.scrape(fixtureDocument("tempodrom/tempodrom-programme-performed-by.html", baseUrl))

        nights.map { it.eventDate } shouldContainExactly listOf(LocalDate.of(2026, 10, 22), LocalDate.of(2026, 10, 23))
        nights.forEach {
            it.title shouldBe "Nights on Broadway"
            it.subtitle shouldBe "A Tribute to the BEE GEES performed by NIGHT FEVER"
            it.eventType shouldBe "CONCERT"
            it.artists shouldContainExactly listOf(ScrapedArtist("Night Fever", ArtistRole.HEADLINER))
        }
    }

    @Test
    fun `bills no act for a show of another artist's songs that names no band`() {
        // "WAHNSINN!" is a Wolfgang Petry show, and its blurb never names the band (#4341).
        listOf("wahnsinn-2026-11-01_19", "wahnsinn-2027-02-21_19").forEach { id ->
            val show = event(id)
            show.title shouldBe "WAHNSINN!"
            show.eventType shouldBe "CONCERT"
            show.artists.shouldBeEmpty()
        }
        event("wahnsinn-2027-02-21_19").subtitle shouldBe "Die Show 2027 - Die Jubiläumstournee - Mit den Hits von Wolfgang Petry"
        scrapeOne("Wahnsinn", "Die beste Wolfgang Petry Party geht weiter").artists.shouldBeEmpty()
        // A word between `den` and `Hits`: the Michael Jackson show minted `Beat It!` (/artist-cleanup).
        scrapeOne("BEAT IT!", "DIE ERFOLGSSHOW ÜBER DEN KING OF POP! Mit den größten Hits von Michael Jackson").artists.shouldBeEmpty()
    }

    @Test
    fun `bills the support a tour line names after a plus (event 16911)`() {
        scrapeOne("Wilco", "WILCOWORLD TOUR + PRATT & MOODY | verlegt aus Huxleys").artists shouldContainExactly
            listOf(ScrapedArtist("Wilco", ArtistRole.HEADLINER, titleDerived = true), ScrapedArtist("Pratt & Moody", ArtistRole.SUPPORT))
        // Event 16714: a plus between two notes names no act.
        scrapeOne("Culcha Candela", "Ersatztermin vom 27.06.2026 aus der Zitadelle + Ersatztermin Tempodrom 23.03.2027")
            .artists
            .map { it.name } shouldContainExactly listOf("Culcha Candela")
    }

    @Test
    fun `keeps the act of a line that names its own greatest hits`() {
        scrapeOne("Roland Kaiser", "Mit den größten Hits aus 50 Jahren").artists.map { it.name } shouldContainExactly listOf("Roland Kaiser")
    }

    @Test
    fun `bills the band a show of another artist's songs names after performed by`() {
        scrapeOne("WAHNSINN!", "Die Show - Mit den Hits von Wolfgang Petry performed by DIE WOLLE BAND").artists shouldContainExactly
            listOf(ScrapedArtist("Die Wolle Band", ArtistRole.HEADLINER))
    }

    @Test
    fun `keeps the act of a line that only ends in a show or names other hits`() {
        // A comedian's tour line ends in "-SHOW", and "Die Show" counts only at the start of the line.
        scrapeOne("DR. POP", "„HITVERDÄCHTIG – DIE MUSIK-COMEDY-STAND-UP-SHOW“!").artists.map { it.name } shouldContainExactly
            listOf("DR. POP")
        scrapeOne("Till Reiners", "„DAS IST ALLES TEIL DER SHOW“").artists.map { it.name } shouldContainExactly listOf("Till Reiners")
        scrapeOne("Dabeull", "Live Band in Berlin - Die Show geht weiter").artists.map { it.name } shouldContainExactly listOf("Dabeull")
    }

    @Test
    fun `bills no act for a tribute show under a long title, over several days and in every status`() {
        val longTitle = "WAHNSINN! Die große Wolfgang Petry Geburtstagsparty zum 75. Geburtstag und 50. Bühnenjubiläum mit allen Hits"
        val statuses = listOf("EventScheduled", "EventCancelled", "EventPostponed", "EventRescheduled", "EventMovedOnline")
        statuses.forEach { status ->
            val html =
                """
                <html><body><script type="application/ld+json">[
                  {"@type": "Event", "name": "$longTitle", "description": "Die Show 2027 - Mit den Hits von Wolfgang Petry | Große Arena",
                   "startDate": "2027-02-21T23:00:00+01:00", "endDate": "2027-02-23T01:00:00+01:00", "eventStatus": "https://schema.org/$status",
                   "url": "https://www.tempodrom.de/event/wahnsinn_2027-02-21_23/"}
                ]</script></body></html>
                """.trimIndent()
            val show = scraper.scrape(Jsoup.parse(html, baseUrl)).single()

            show.artists.shouldBeEmpty()
            show.title shouldBe longTitle
            show.endDate shouldBe LocalDate.of(2027, 2, 23)
            show.room shouldBe "Große Arena"
        }
    }

    @Test
    fun `keeps a performed-by band whole and its styling as written`() {
        scrapeOne("The Music of Abba", "A Tribute performed by Waterloo & The Dancing Queens").artists.map { it.name } shouldContainExactly
            listOf("Waterloo & The Dancing Queens")
    }

    @Test
    fun `bills the act in front of sings and of a bracketed show`() {
        event("thomas_anders_sings_modern_talking_2027-05-16_20").artists.map { it.name } shouldContainExactly listOf("Thomas Anders")
        scrapeOne("SHADEN (أنا إمرأة تعبانة) Show", "// Berlin | Kleine Arena").artists.map { it.name } shouldContainExactly listOf("SHADEN")
    }

    @Test
    fun `does not store the listing URL as a ticket link`() {
        // Many offers repeat the event's own URL; only a genuinely external shop link is a ticket.
        events.none { it.ticketUrl != null && it.ticketUrl == it.sourceUrl } shouldBe true
    }

    // The JSON-LD is script content, which Jsoup hands back undecoded, and the CMS escapes what it
    // writes there. Left raw, "&amp;" reached the title, the derived headliner and both slugs
    // (`scala-amp-kolacny-brothers`), and hid the `&` from the co-bill splitter.
    @Test
    fun `decodes the HTML entities the venue leaves in its JSON-LD`() {
        events.map { it.title }.none { it.contains("&amp;") } shouldBe true
        events.flatMap { it.artists }.map { it.name }.none { it.contains("&amp;") } shouldBe true

        event("beisenherz_und_polak-friendly_fire_2026-09-13_19").title shouldBe "Beisenherz & Polak - Friendly Fire"
    }

    @Test
    fun `cuts the show after two acts before splitting them`() {
        // Stored as `Polak - Friendly Fire` until V167 (#3415).
        event("beisenherz_und_polak-friendly_fire_2026-09-13_19").artists.map { it.name } shouldContainExactly
            listOf("Beisenherz", "Polak")
        events.first { it.title == "Elena Uhlig & Fritz Karl" }.artists.map { it.name } shouldContainExactly
            listOf("Elena Uhlig", "Fritz Karl")
        tempodromActs("Clemens Brock - Der Vadda") shouldBe "Clemens Brock - Der Vadda"
    }

    @Test
    fun `bills the act without a companions tail and keeps the tail in the title`() {
        // Billed `Olaf Schubert Und Seine Freunde`, which the Wikidata comedian rule did not match (#6634). The name is de-shouted on upsert.
        val schubert = event("olaf_schubert_und_seine_freunde_2027-04-11_18")

        schubert.title shouldBe "OLAF SCHUBERT UND SEINE FREUNDE"
        schubert.artists.map { it.name } shouldContainExactly listOf("OLAF SCHUBERT")
        tempodromActs("Carolin Kebekus und ihre Freunde") shouldBe "Carolin Kebekus"
        tempodromActs("Max Mutzke & Friends") shouldBe "Max Mutzke"
        tempodromActs("DEINE FREUNDE") shouldBe "DEINE FREUNDE"
    }

    @Test
    fun `keeps a decoded ampersand act whole instead of splitting it into two headliners`() {
        // Decoding exposes the `&` to the co-bill splitter; this choir is one act, not two.
        val scala = events.first { it.title == "Scala & Kolacny Brothers" }

        scala.artists shouldContainExactly listOf(ScrapedArtist("Scala & Kolacny Brothers", ArtistRole.HEADLINER, titleDerived = true))
    }

    @Test
    fun `drops the snooker and the esports tournament`() {
        // "Snooker" / "German Masters 2027" (#2470) and "GeoGuessr" / "World Championship - 4" (#2478).
        events.none { it.sourceId.startsWith("tempodrom:snooker") } shouldBe true
        events.none { it.title.contains("Masters", ignoreCase = true) } shouldBe true
        events.none { it.sourceId.startsWith("tempodrom:geoguessr") } shouldBe true
    }

    @Test
    fun `drops an esports format line and keeps a world championship that names no game`() {
        val html =
            """
            <html><body><script type="application/ld+json">[
              {"@type": "Event", "name": "Berlin Major", "description": "E-Sport Finals 2027",
               "startDate": "2027-04-04T19:00:00+02:00", "url": "https://www.tempodrom.de/event/bm_2027-04-04_19/"},
              {"@type": "Event", "name": "Showdance", "description": "World Championship 2027",
               "startDate": "2027-04-05T20:00:00+02:00", "url": "https://www.tempodrom.de/event/sd_2027-04-05_20/"}
            ]</script></body></html>
            """.trimIndent()

        scraper.scrape(Jsoup.parse(html, baseUrl)).map { it.title } shouldContainExactly listOf("Showdance")
    }

    @Test
    fun `drops a row whose format line names the sport and keeps a near miss`() {
        val html =
            """
            <html><body><script type="application/ld+json">[
              {"@type": "Event", "name": "Premier League", "description": "Darts 2027",
               "startDate": "2027-03-04T19:00:00+01:00", "url": "https://www.tempodrom.de/event/pl_2027-03-04_19/"},
              {"@type": "Event", "name": "Masters of Rock", "description": "Boxenstopp Tour",
               "startDate": "2027-03-05T20:00:00+01:00", "url": "https://www.tempodrom.de/event/mor_2027-03-05_20/"}
            ]</script></body></html>
            """.trimIndent()

        scraper.scrape(Jsoup.parse(html, baseUrl)).map { it.title } shouldContainExactly listOf("Masters of Rock")
    }

    private fun scrapeOne(
        name: String,
        description: String
    ): ScrapedEvent {
        val html =
            """
            <html><body><script type="application/ld+json">[
              {"@type": "Event", "name": "$name", "description": "$description",
               "startDate": "2027-04-04T19:00:00+02:00", "url": "https://www.tempodrom.de/event/x_2027-04-04_19/"}
            ]</script></body></html>
            """.trimIndent()
        return scraper.scrape(Jsoup.parse(html, baseUrl)).single()
    }

    @Test
    fun `moves the room the description ends in from the subtitle to the room`() {
        val polak = event("oliver_polak_2026-11-28_20")
        polak.room shouldBe "Kleine Arena"

        val azeem = scrapeOne("Azeem Banatwalla", "Germany Tour | Kleine Arena")
        azeem.subtitle shouldBe "Germany Tour"
        azeem.room shouldBe "Kleine Arena"

        scrapeOne("Abdullah Sbeih", "Proposal | Stand-Up Comedy Show | Kleine Arena").subtitle shouldBe "Proposal | Stand-Up Comedy Show"
        scrapeOne("Big Act", "World Tour | Große Arena").room shouldBe "Große Arena"
    }

    @Test
    fun `stores a description that is only the room as the room and no subtitle`() {
        val robby = scrapeOne("Robby Hoffman", "Kleine Arena")

        robby.subtitle.shouldBeNull()
        robby.room shouldBe "Kleine Arena"
    }

    @Test
    fun `drops the separator a format line opens with and a line that is only the city`() {
        val shaden = scrapeOne("SHADEN (أنا إمرأة تعبانة) Show", "// Berlin | Kleine Arena")
        shaden.subtitle.shouldBeNull()
        shaden.room shouldBe "Kleine Arena"

        val popDivas = scrapeOne("Pop Divas - Der Soundtrack Deines Lebens", "- Das Tribute-Konzert Der Superstars")
        popDivas.subtitle shouldBe "Das Tribute-Konzert Der Superstars"
        popDivas.room.shouldBeNull()

        scrapeOne("Some Act", "– Live 2027 | Große Arena").subtitle shouldBe "Live 2027"
        scrapeOne("Some Act", "/ Berlin").subtitle.shouldBeNull()
        scrapeOne("Some Act", "Berlin Calling Tour - Teil 2").subtitle shouldBe "Berlin Calling Tour - Teil 2"
        scrapeOne("Some Act", "Live in Berlin").subtitle shouldBe "Live in Berlin"
    }

    @Test
    fun `keeps a description without a room whole and leaves the room empty`() {
        val event = scrapeOne("Some Act", "Tour 2026 | Ersatztermin vom 07.05.2026")

        event.subtitle shouldBe "Tour 2026 | Ersatztermin vom 07.05.2026"
        event.room.shouldBeNull()
        scrapeOne("Arena Rock", "Arena Tour").room.shouldBeNull()
    }

    @Test
    fun `returns no events for a page without JSON-LD`() {
        scraper.scrape(Jsoup.parse("<html><body><main></main></body></html>", baseUrl)).shouldBeEmpty()
    }

    @Test
    fun `returns no events for an unparseable JSON-LD block`() {
        val html = """<html><body><script type="application/ld+json">{ not json </script></body></html>"""
        scraper.scrape(Jsoup.parse(html, baseUrl)).shouldBeEmpty()
    }

    @Test
    fun `leaves the start empty at the midnight placeholder (event 15369)`() {
        val html =
            """
            <html><body><script type="application/ld+json">[
              {"@type": "Event", "name": "KANSAS", "description": "European Tour", "startDate": "2027-06-27T00:00:00",
               "url": "https://www.tempodrom.de/event/kansas_2027-06-27_00/"}
            ]</script></body></html>
            """.trimIndent()

        val kansas = scraper.scrape(Jsoup.parse(html, baseUrl)).single()

        kansas.eventDate shouldBe LocalDate.of(2027, 6, 27)
        kansas.startTime.shouldBeNull()
    }
}
