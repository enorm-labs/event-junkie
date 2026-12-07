package de.norm.events.scraper.bogen47

import de.norm.events.common.BERLIN
import de.norm.events.event.ArtistRole
import de.norm.events.event.EventStatus
import de.norm.events.event.EventType
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.fixtureText
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.collections.shouldNotBeEmpty
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.LocalDate
import java.time.LocalTime

/**
 * Unit tests for [Bogen47ApiScraper], parsing the saved WordPress REST fixtures of LARK and Fitzroy.
 *
 * The scraper drops past-dated events, so every test runs against a fixed clock pinned to the day
 * the fixture was captured (2026-08-01).
 */
class Bogen47ApiScraperTest {
    private val clock: Clock = Clock.fixed(LocalDate.of(2026, 8, 1).atStartOfDay(BERLIN).toInstant(), BERLIN)
    private val scraper = Bogen47ApiScraper(EventSource.LARK, "https://larkberlin.com/events/", LARK_EVENT_TYPES, clock)

    private val page: Bogen47Page by lazy { scraper.scrapePage(fixtureText("bogen47/lark-events.json")) }
    private val events: List<ScrapedEvent> by lazy { page.entries.map { it.event } }

    private fun eventTitled(title: String): ScrapedEvent = events.first { it.title == title }

    /** One `Live` post with [title] as the API renders it, entities included. */
    private fun liveEventTitled(title: String): ScrapedEvent =
        scraper
            .scrapePage(
                """
                [{"id":9,"link":"https://larkberlin.com/event/x/","date":"2026-09-27T19:00:00",
                  "title":{"rendered":"$title"},"acf":{"event_type":"Live"},"featured_media":0}]
                """.trimIndent()
            ).entries
            .single()
            .event

    @Test
    fun `scrapePage keeps only upcoming events and reports the page's shape`() {
        // The captured page holds 100 posts spanning 2026-02-19 … 2027-02-27; 20 are upcoming.
        page.postCount shouldBe 100
        page.oldestDate shouldBe LocalDate.of(2026, 2, 19)
        events shouldHaveSize 20
        events.none { it.eventDate < LocalDate.of(2026, 8, 1) } shouldBe true
    }

    @Test
    fun `scrapePage extracts every field of a fully populated concert`() {
        val event = eventTitled("Ben Morgan")

        event.eventDate shouldBe LocalDate.of(2026, 10, 8)
        // The venue renders this time as "Doors"; it publishes no separate start time.
        event.doorsTime shouldBe LocalTime.of(19, 0)
        event.startTime.shouldBeNull()
        event.eventType shouldBe EventType.CONCERT.name
        event.sourceId shouldBe "lark:7183"
        event.sourceUrl shouldBe "https://larkberlin.com/event/ben-morgan/"
        event.ticketUrl.shouldNotBeNull() shouldContain "schoneberg.de"
        event.description.shouldNotBeNull() shouldContain "Ben Morgan"
        event.status shouldBe EventStatus.SCHEDULED.name
        event.soldOut shouldBe false
        event.artists.map { it.name } shouldContainExactly listOf("Ben Morgan")
    }

    // Audit T-8: acf.event_description is markup, not text — it arrives with <p class="p1">
    // wrappers and <a href> links, and one event's whole description is a single anchor tag.
    // Stored raw, those tags reached the frontend verbatim.
    @Test
    fun `scrapePage renders the HTML description down to plain text`() {
        val descriptions = events.mapNotNull { it.description }

        descriptions.shouldNotBeEmpty()
        descriptions.forEach { description ->
            description shouldNotContain "<p"
            description shouldNotContain "<a "
            description shouldNotContain "</a>"
            description shouldNotContain "href="
            description shouldNotContain "&amp;"
            description shouldNotContain "&#8211;"
        }
        // The visible text survives the strip.
        eventTitled("Ben Morgan").description.shouldNotBeNull() shouldContain "Ben Morgan"
    }

    @Test
    fun `scrapePage reads the doors time from the post date, not the stale ACF field`() {
        // acf.event_doors_time is 19:00 on every post; this show's real doors time is 18:30, and
        // trusting the ACF field would put doors after the start.
        eventTitled("Kids with Buns").doorsTime shouldBe LocalTime.of(18, 30)
        eventTitled("FEUCHT").doorsTime shouldBe LocalTime.of(23, 59)
    }

    @Test
    fun `scrapePage reads a sold-out marker out of the title and strips it`() {
        val event = eventTitled("Flower Face")

        event.soldOut shouldBe true
        // acf.event_status reads "Scheduled" on every post, so sold-out is not a status here.
        event.status shouldBe EventStatus.SCHEDULED.name
        event.artists.map { it.name } shouldContainExactly listOf("Flower Face")
    }

    @Test
    fun `scrapePage bills a title's support act as SUPPORT`() {
        val event = eventTitled("Stu Larsen + Tim Hart (support)")

        event.artists.map { it.name } shouldContainExactly listOf("Stu Larsen", "Tim Hart")
        event.artists.map { it.role } shouldContainExactly listOf(ArtistRole.HEADLINER, ArtistRole.SUPPORT)
    }

    @Test
    fun `scrapePage bills both sides of a versus night, not its name, as event 13084`() {
        val event = liveEventTitled("HONKY DONK vs Mordorkore: 𝔅𝔞𝔱𝔱𝔩𝔢 𝔬𝔣 𝔱𝔥𝔢 𝔍𝔢𝔰𝔱𝔢𝔯𝔷")

        event.artists.map { it.name } shouldContainExactly listOf("HONKY DONK", "Mordorkore")
    }

    @Test
    fun `scrapePage keeps a band whose name holds vs when no night name follows`() {
        liveEventTitled("Bear vs Shark").artists.map { it.name } shouldContainExactly listOf("Bear vs Shark")
    }

    @Test
    fun `scrapePage bills the acts of a DJ night, not its series, epithet or joiners`() {
        // 27 September 2026, as the API renders the title.
        val event = liveEventTitled("Hum w/ Kyle Hall b2b K15, Mamalia&#8217;The first lady of modern funk&#8217;ft.Mauricio Fleury, Bulma Brief")

        event.artists.map { it.name } shouldContainExactly listOf("Kyle Hall", "K15", "Mamalia", "Mauricio Fleury", "Bulma Brief")
        event.artists.map { it.role }.toSet() shouldBe setOf(ArtistRole.HEADLINER)
    }

    @Test
    fun `scrapePage keeps a support act after a tour tail`() {
        val event = liveEventTitled("Greg Mendez &#8211; BEAUTY LAND TOUR +  Lily Seabird (support)")

        event.artists.map { it.name to it.role } shouldContainExactly
            listOf("Greg Mendez" to ArtistRole.HEADLINER, "Lily Seabird" to ArtistRole.SUPPORT)
    }

    /** One post typed [eventType] with [title] and a description of [descriptionHtml], a JSON string body. */
    private fun eventDescribed(
        title: String,
        descriptionHtml: String,
        eventType: String = "Concert"
    ): ScrapedEvent =
        scraper
            .scrapePage(
                """
                [{"id":10,"link":"https://larkberlin.com/event/d/","date":"2026-09-28T19:00:00",
                  "title":{"rendered":"$title"},
                  "acf":{"event_type":"$eventType","event_description":"$descriptionHtml"},"featured_media":0}]
                """.trimIndent()
            ).entries
            .single()
            .event

    @Test
    fun `scrapePage bills a showcase night's bulleted line-up, not its name`() {
        // Post 7604 as the API served it on 2026-10-15: the bullets come with a blank line between each.
        val event =
            scraper
                .scrapePage(fixtureText("bogen47/lark-event-kulturschocktherapie.json"))
                .entries
                .single()
                .event

        event.title shouldBe "KULTURSCHOCKTHERAPIE"
        event.eventType shouldBe EventType.CONCERT.name
        event.artists.map { it.name } shouldContainExactly listOf("Sin Davis", "Deadboyboo", "Eaven X Oceans11", "HATE/LOVE", "Lilyth", "t1m")
        event.artists.map { it.role }.toSet() shouldBe setOf(ArtistRole.HEADLINER)
    }

    @Test
    fun `scrapePage bills the acts under Live and DJs labels, not the night's name`() {
        // Event 14576: LARK typed the night a concert, and Fitzroy the same night a party.
        val description =
            """<p>La Regla regresa con todo el sabor cubano!</p><p>Live</p><p>LA MEKANICA</p><p>DJs</p><p>SHERRYAERI</p>""" +
                """<p>COCO:SAOCO</p><p>DJ BONGO</p><p>Background Infos zur Party:</p><p>Seit 1999 ist La Regla eine Institution.</p>"""
        val expected =
            listOf("LA MEKANICA" to ArtistRole.HEADLINER, "SHERRYAERI" to ArtistRole.DJ, "COCO:SAOCO" to ArtistRole.DJ, "DJ BONGO" to ArtistRole.DJ)

        eventDescribed("La Regla", description).artists.map { it.name to it.role } shouldContainExactly expected
        eventDescribed("La Regla", description, eventType = "Party").artists.map { it.name to it.role } shouldContainExactly expected
    }

    // Event 16329 billed the artists `a night` and `a day double`, the title split at `and`; post 7842 on 2026-12-06.
    @Test
    fun `scrapePage bills the acts of a Schedule block, not the release the title names`() {
        val description =
            """⛧ Silver Omen ⛧ takes the stage of LARK on January 22nd joined by Melvin Hein and DJ James.\r\n\r\n✩ Schedule:\r\n""" +
                """⋆ 7 PM - Doors Open\r\n⋆ 7:45 PM - Melvin Hein\r\n⋆ 8:30 PM - Silver Omen\r\n⋆ 9:30 PM - DJ Set - James\r\n\r\n""" +
                """☆彡 About tickets & pricing:\r\n⋆ General admission and door tickets at 15 EUR"""
        val artists = eventDescribed("a night and a day double ep release party", description, eventType = "").artists
        val night = LocalDate.of(2026, 9, 28)

        artists.map { it.name to it.role } shouldContainExactly listOf("Silver Omen" to ArtistRole.HEADLINER, "Melvin Hein" to ArtistRole.SUPPORT)
        artists.map { it.setStart } shouldContainExactly
            listOf(night.atTime(20, 30).atZone(BERLIN).toInstant(), night.atTime(19, 45).atZone(BERLIN).toInstant())
    }

    // `Florence and the Machine` is an act with `and` in its name: only a schedule of two acts replaces the title's billing.
    @Test
    fun `scrapePage keeps the title's act beside a schedule that names one act`() {
        val description = """✩ Schedule:\r\n⋆ 7 PM - Doors Open\r\n⋆ 8 PM - Florence and the Machine"""

        eventDescribed("Florence and the Machine", description, eventType = "").artists.map { it.name } shouldContainExactly
            listOf("Florence and the Machine")
    }

    @Test
    fun `scrapePage keeps the title's act when a Live label names one act only`() {
        eventDescribed("Ben Morgan", """<p>Live</p><p>Ben Morgan</p><p>Tickets an der Abendkasse und online erhältlich.</p>""")
            .artists
            .map { it.name } shouldContainExactly listOf("Ben Morgan")
    }

    // Event 15713: seven name lines with no bullets are the bill, and the night's name is not an act.
    @Test
    fun `scrapePage bills an unbulleted list of names`() {
        eventDescribed(
            "low harvest saturday night",
            """Chickenmilk dot com \r\nANTHEM \r\nshyweek\r\nghula \r\ndj stuart (ai_dubai)\r\nproductmusic\r\nsoumdcloud"""
        ).artists.map { it.name } shouldContainExactly
            listOf("Chickenmilk dot com", "ANTHEM", "shyweek", "ghula", "dj stuart", "productmusic", "soumdcloud")
    }

    // Post 7817 billed the night's title, `Mavka` and `The Witch And The Devils`, and missed two of the three acts (#6092).
    @Test
    fun `scrapePage bills the names under a PROGRAM label, not the night's title`() {
        val description =
            """PROGRAM:\r\npanna vmerla\r\nMavka\r\nZaraBudu\r\n+ Charity auction\r\n+ Charity raffle\r\n+ Jewellery for sale\r\n""" +
                """♡ Hosted by: Jane Doe\r\n\r\nDRESS CODE: Optional! Feel free to transform yourself.\r\nENTRY: By donation."""
        val artists = eventDescribed("MAVKA, THE WITCH AND THE DEVILS", description, eventType = "").artists

        artists.map { it.name } shouldContainExactly listOf("panna vmerla", "Mavka", "ZaraBudu")
        artists.map { it.role }.toSet() shouldBe setOf(ArtistRole.HEADLINER)
    }

    @Test
    fun `scrapePage reads every spelling of the line-up label`() {
        listOf("PROGRAM:", "Programme:", "Programm:", "LINE-UP:", "Line up:", "Lineup:").forEach { label ->
            eventDescribed("Night Title", """$label\r\nSin Davis\r\nLilyth""").artists.map { it.name } shouldContainExactly
                listOf("Sin Davis", "Lilyth")
        }
    }

    @Test
    fun `scrapePage ends a PROGRAM block at a blank line, a plus, a heart or a label`() {
        listOf(
            """PROGRAM:\r\nSin Davis\r\nLilyth\r\n\r\nt1m""",
            """PROGRAM:\r\nSin Davis\r\nLilyth\r\n+ t1m""",
            """PROGRAM:\r\nSin Davis\r\nLilyth\r\n♡ t1m""",
            """PROGRAM:\r\nSin Davis\r\nLilyth\r\nDoors: 19:00\r\nt1m"""
        ).forEach { description ->
            eventDescribed("Night Title", description).artists.map { it.name } shouldContainExactly listOf("Sin Davis", "Lilyth")
        }
    }

    // Posts 7137 and 7082 set a blank line under `Lineup:` and between the names; their titles bill the acts.
    @Test
    fun `scrapePage keeps the title's act when a PROGRAM block holds fewer than two names`() {
        listOf(
            """PROGRAM:\r\nSin Davis\r\n+ Charity auction""",
            """Lineup:\r\n\r\nSin Davis\r\n\r\nLilyth\r\n\r\nt1m"""
        ).forEach { description ->
            eventDescribed("Ben Morgan", description).artists.map { it.name } shouldContainExactly listOf("Ben Morgan")
        }
    }

    // Event 15712: the acts after "With music from", without the secret one.
    @Test
    fun `scrapePage bills the acts after With music from`() {
        eventDescribed(
            "A Year for All",
            """<p>Doors: 19:00<br>With music from Sally Dige, Matching Outfits and a secret act (tba soon)<br>Followed by open stage for karaoke</p>"""
        ).artists.map { it.name } shouldContainExactly listOf("Sally Dige", "Matching Outfits")
    }

    @Test
    fun `scrapePage keeps the title's act when the description holds only two bullets`() {
        val event = eventDescribed("Ben Morgan", """Mit dabei:\r\n- Tickets 20 €\r\n- Einlass 19 Uhr""")

        event.artists.map { it.name } shouldContainExactly listOf("Ben Morgan")
    }

    @Test
    fun `scrapePage reads bullets with en dashes, bullet signs and trailing notes, and skips a dash-only line`() {
        val event =
            eventDescribed(
                "Punk Night",
                """<p>– GUILE (TSOL, X-Kalay)</p><p>--</p><p>• Sin Davis</p><p>-Lilyth</p><p>- t1m</p>"""
            )

        event.artists.map { it.name } shouldContainExactly listOf("GUILE", "Sin Davis", "Lilyth", "t1m")
    }

    @Test
    fun `scrapePage ends a bullet run at a line of prose`() {
        val event = eventDescribed("Ben Morgan", """- Sin Davis\n- Lilyth\nund viele mehr\n- t1m""")

        event.artists.map { it.name } shouldContainExactly listOf("Ben Morgan")
    }

    @Test
    fun `scrapePage bills no act for a party whose description lists bullets`() {
        val event = eventDescribed("UNORDNUNGSAMT", """- Sin Davis\n- Lilyth\n- t1m""", eventType = "Club")

        event.eventType shouldBe EventType.PARTY.name
        event.artists shouldHaveSize 0
    }

    @Test
    fun `scrapePage bills a party's timetable as DJs with their sets`() {
        // Event 12349: a b2b splits, a label in brackets goes, and the "&" in a crew's name stays.
        val event =
            eventDescribed(
                "Melodic showcase",
                """<p>See you!</p><p>23:00–02:00: FERDI b2b Kühni (melodic)</p><p>02:00–04:00: Olga Korol (Body Parts)</p>""" +
                    """<p>04:00–06:00: Manolito &amp; Sons</p>""",
                eventType = "Party"
            )

        event.eventType shouldBe EventType.PARTY.name
        event.artists.map { it.name to it.role } shouldContainExactly
            listOf("FERDI", "Kühni", "Olga Korol", "Manolito & Sons").map { it to ArtistRole.DJ }
        // Kühni plays with FERDI; the `&` of a crew joins no pair (#5753).
        event.artists.map { it.b2bWithPrevious } shouldContainExactly listOf(false, true, false, false)
        val night = LocalDate.of(2026, 9, 28)
        event.artists.first().setStart shouldBe night.atTime(23, 0).atZone(BERLIN).toInstant()
        event.artists.first().setEnd shouldBe
            night
                .plusDays(1)
                .atTime(2, 0)
                .atZone(BERLIN)
                .toInstant()
        event.artists.last().setStart shouldBe
            night
                .plusDays(1)
                .atTime(4, 0)
                .atZone(BERLIN)
                .toInstant()
    }

    @Test
    fun `scrapePage bills a running order's live slots LIVE and splits a slot's acts at a plus`() {
        // Event 16314 (#5843): `(live)` marks a live set, any other note a DJ set; `+` joins two acts in one slot.
        val event =
            eventDescribed(
                "Last Resort x Radical Sounds Latin America",
                """<p>21:00 - 22:00 Basy Tropikalne (dj set)<br>22:00 - 23:00 Popon (live)<br>""" +
                    """23:00 - 01:00 Viiaan + Lloydfears (dj set with an MC)<br>01:00 - 02:30 Orieta Chrem (dj set)<br>""" +
                    """02:30 - 04:00 Siete Catorce (live)</p>""",
                eventType = "Party"
            )

        event.artists.map { it.name to it.role } shouldContainExactly
            listOf(
                "Basy Tropikalne" to ArtistRole.DJ,
                "Popon" to ArtistRole.LIVE,
                "Viiaan" to ArtistRole.DJ,
                "Lloydfears" to ArtistRole.DJ,
                "Orieta Chrem" to ArtistRole.DJ,
                "Siete Catorce" to ArtistRole.LIVE
            )
        event.artists.map { it.b2bWithPrevious } shouldContainExactly listOf(false, false, false, true, false, false)
        val night = LocalDate.of(2026, 9, 28)
        val slot =
            night.atTime(23, 0).atZone(BERLIN).toInstant() to
                night
                    .plusDays(1)
                    .atTime(1, 0)
                    .atZone(BERLIN)
                    .toInstant()
        event.artists.filter { it.name in setOf("Viiaan", "Lloydfears") }.map { it.setStart to it.setEnd } shouldContainExactly listOf(slot, slot)
        event.artists.last().setEnd shouldBe
            night
                .plusDays(1)
                .atTime(4, 0)
                .atZone(BERLIN)
                .toInstant()
    }

    @Test
    fun `scrapePage bills the guests a party's description says are joining`() {
        // Event 12348: the residents after "alongside" go unnamed.
        val event =
            eventDescribed(
                "SUPERSONIC",
                """<p>Joining us are Eline and Carmelina, alongside our trusted SUPERSONIC residents, each bringing their own flavour.</p>""",
                eventType = "Party"
            )

        event.artists.map { it.name to it.role } shouldContainExactly listOf("Eline" to ArtistRole.DJ, "Carmelina" to ArtistRole.DJ)
    }

    @Test
    fun `scrapePage bills event 13951's presents bill as DJs when its description names nobody`() {
        val event =
            eventDescribed(
                "TEMPO GALLERY presents: Olsvanger, KINTEL, Ian Zunich, and Hyperbole",
                """<p>TEMPO has officially moved to Berlin, with a brand new home.</p>""",
                eventType = "Party"
            )

        event.artists.map { it.name to it.role } shouldContainExactly
            listOf("Olsvanger", "KINTEL", "Ian Zunich", "Hyperbole").map { it to ArtistRole.DJ }
    }

    @Test
    fun `scrapePage bills the acts after a party title's star and both sides of its versus night (#5115)`() {
        // Fitzroy posts 5134 and 5122 as the API served them on 2026-11-15; neither description names its DJs in a form read here.
        val fitzroyClock = Clock.fixed(LocalDate.of(2026, 11, 15).atStartOfDay(BERLIN).toInstant(), BERLIN)
        val events =
            Bogen47ApiScraper(EventSource.FITZROY, "https://fitzroy-berlin.de/events/", emptyMap(), fitzroyClock)
                .scrapePage(fixtureText("bogen47/fitzroy-title-bills.json"))
                .entries
                .map { it.event }

        fun billOf(id: Long) = events.single { it.sourceId == "fitzroy:$id" }.artists

        billOf(5134).map { it.name to it.role } shouldContainExactly listOf("Mama Snake", "Jan Loup", "Cryptofauna").map { it to ArtistRole.DJ }
        billOf(5122).map { it.name } shouldContainExactly listOf("HONKY DONK", "Mordorkore")
        (billOf(5134) + billOf(5122)).all { it.titleDerived } shouldBe true
    }

    @Test
    fun `scrapePage bills the acts after a party title's with, not its head (event 14612)`() {
        val event =
            eventDescribed(
                "FILLAN with ADNS, Malingula, Matthieu P, sinkaaf",
                "<p>ADNS<br>Malingula<br>Matthieu P<br>sinkaaf<br>more tba</p>",
                eventType = "Party"
            )

        event.artists.map { it.name to it.role } shouldContainExactly
            listOf("ADNS", "Malingula", "Matthieu P", "sinkaaf").map { it to ArtistRole.DJ }
    }

    @Test
    fun `scrapePage types a LARK night naming the sister club a party, with no acts (event 14615)`() {
        val event = eventDescribed("Baile Trama NYE – Lark & Fitzroy", "<p>NYE!</p>", eventType = "")

        event.eventType shouldBe EventType.PARTY.name
        event.artists shouldHaveSize 0
    }

    @Test
    fun `scrapePage collapses a paragraph gap that holds a line of spaces (event 14614)`() {
        eventDescribed("Prima Queen", """A \r\n\r\n \r\n\r\nB\r\nC""").description shouldBe "A \n\nB\nC"
    }

    @Test
    fun `scrapePage bills nobody for a party title with one name after its star`() {
        eventDescribed("Night Shift ★ Winter Edition", "<p>See you there.</p>", eventType = "Party").artists shouldHaveSize 0
    }

    @Test
    fun `scrapePage bills a party's name-and-handle lines as DJs, without the handles`() {
        // Event 10154 (#4394), handles masked: the credit line closes the run and bills nobody.
        val event =
            eventDescribed(
                "Insolar (Day Into Night)",
                """<p>the sun went down.</p><p>Eliza b2b Rompa @one.a @two_b<br>Marius Bø @three___c<br>Miran N @four.d<br>""" +
                    """Greta @five<br>artwork by @six</p>""",
                eventType = "Party"
            )

        event.artists.map { it.name to it.role } shouldContainExactly
            listOf("Eliza", "Rompa", "Marius Bø", "Miran N", "Greta").map { it to ArtistRole.DJ }
    }

    @Test
    fun `scrapePage bills nobody for two handle lines, a credit or a handle in prose`() {
        eventDescribed("Two", """<p>Marius Bø @one<br>Greta @two<br>artwork by @three</p>""", eventType = "Party").artists shouldHaveSize 0
        eventDescribed("Prose", """<p>We welcome @one for her debut.<br>Next, @two takes over.<br>Picture shoot by @three</p>""", eventType = "Party")
            .artists shouldHaveSize 0
    }

    @Test
    fun `scrapePage reads one clock line in a party's description as no timetable`() {
        eventDescribed("Circuit Design Sessions", """<p>Sat. 21.11.2026 13:00 - 20:00</p><p>22:00: Doors</p>""", eventType = "Party")
            .artists shouldHaveSize 0
    }

    @Test
    fun `scrapePage keeps a title's support act beside a bulleted line-up`() {
        val event = eventDescribed("Showcase + Lily Seabird (support)", """- Sin Davis\n\n- Lilyth\n\n- t1m""")

        event.artists.map { it.name to it.role } shouldContainExactly
            listOf(
                "Sin Davis" to ArtistRole.HEADLINER,
                "Lilyth" to ArtistRole.HEADLINER,
                "t1m" to ArtistRole.HEADLINER,
                "Lily Seabird" to ArtistRole.SUPPORT
            )
    }

    @Test
    fun `scrapePage strips an en-dash tour tail from the derived act`() {
        // The venue writes tour tails with an en dash, which the shared ASCII-hyphen stripper misses.
        eventTitled("Greg Mendez – BEAUTY LAND TOUR").artists.map { it.name } shouldContainExactly listOf("Greg Mendez")
        eventTitled("Connor Kelly & The Time Warp – Europe 2026").artists.map { it.name } shouldContainExactly
            listOf("Connor Kelly & The Time Warp")
    }

    @Test
    fun `scrapePage bills the act, not its origin note or Tournee tail`() {
        // Post 7676 as the API served it on 2026-10-24, with an empty event type (#3827).
        val event =
            scraper
                .scrapePage(
                    """
                    [{"id":7676,"link":"https://larkberlin.com/event/brazen-barbie/","date":"2026-11-03T19:00:00",
                      "title":{"rendered":"Brazen Barbie (Hip Hop aus Australien) Europa Tournee"},
                      "acf":{"event_type":"","event_organizer":""},"featured_media":0}]
                    """.trimIndent()
                ).entries
                .single()
                .event

        event.eventType shouldBe EventType.CONCERT.name
        event.artists.map { it.name to it.role } shouldContainExactly listOf("Brazen Barbie" to ArtistRole.HEADLINER)
    }

    @Test
    fun `scrapePage classifies the act, not the tour name it carries`() {
        // The shared keyword classifier matches a bare "club", so this gig came back PARTY — and a
        // PARTY title is an event name, so it also lost its headliner.
        val event = eventTitled("LEILA – 20 SOMETHING CLUB TOUR")

        event.eventType shouldBe EventType.CONCERT.name
        event.artists.map { it.name } shouldContainExactly listOf("LEILA")
    }

    @Test
    fun `scrapePage stores no genre or prices as the venue's fields are unused defaults`() {
        val event = eventTitled("Maria Taylor")

        event.genre.shouldBeNull()
        event.pricePresale.shouldBeNull()
        event.priceBoxOffice.shouldBeNull()
        event.priceNote.shouldBeNull()
        event.free shouldBe false
    }

    @Test
    fun `scrapePage carries the featured media id for later poster resolution`() {
        val entry = page.entries.first { it.event.title == "Ben Morgan" }

        entry.featuredMediaId shouldBe 7184L
    }

    @Test
    fun `parseMedia maps attachment ids onto image URLs`() {
        val posters = scraper.parseMedia(fixtureText("bogen47/lark-media.json"))

        posters.size shouldBe 20
        posters[7376L].shouldNotBeNull() shouldContain "larkberlin.com/wp-content/uploads/"
    }

    @Test
    fun `scrapePage types a party title without minting it as an artist`() {
        val json =
            """
            [{"id":1,"link":"https://larkberlin.com/event/x/","date":"2026-09-05T23:00:00",
              "title":{"rendered":"Basement Party"},"acf":{"event_type":"Club"},"featured_media":0}]
            """.trimIndent()

        val parsed =
            scraper
                .scrapePage(json)
                .entries
                .single()
                .event

        parsed.eventType shouldBe EventType.PARTY.name
        parsed.artists shouldHaveSize 0
    }

    @Test
    fun `scrapePage reads a cancellation marker and its note out of the title`() {
        val json =
            """
            [{"id":2,"link":"https://larkberlin.com/event/y/","date":"2026-09-06T19:00:00",
              "title":{"rendered":"COTI &#8211; Live in Berlin CANCELLED (follow ticket link for refunds)"},
              "acf":{},"featured_media":0},
             {"id":3,"link":"https://larkberlin.com/event/z/","date":"2026-09-07T19:00:00",
              "title":{"rendered":"CANCELLED: Le Volume Courbe"},"acf":{},"featured_media":0}]
            """.trimIndent()

        val parsed = scraper.scrapePage(json).entries.map { it.event }

        parsed.map { it.title } shouldContainExactly listOf("COTI – Live in Berlin", "Le Volume Courbe")
        parsed.map { it.status }.toSet() shouldBe setOf(EventStatus.CANCELLED.name)
    }

    @Test
    fun `scrapePage reads every status word the shared title rule knows`() {
        liveEventTitled("Olga Myko fällt leider aus").status shouldBe EventStatus.CANCELLED.name
        liveEventTitled("ABSAGE: Le Volume Courbe").status shouldBe EventStatus.CANCELLED.name
        liveEventTitled("Le Volume Courbe - verschoben").status shouldBe EventStatus.POSTPONED.name
    }

    @Test
    fun `scrapePage records the promoter the venue names`() {
        val json =
            """
            [{"id":4,"link":"https://larkberlin.com/event/p/","date":"2026-09-08T19:00:00",
              "title":{"rendered":"Some Act"},"acf":{"event_organizer":"Trinity Music"},"featured_media":0}]
            """.trimIndent()

        scraper
            .scrapePage(json)
            .entries
            .single()
            .event.promoters shouldContainExactly listOf("Trinity Music")
    }

    @Test
    fun `scrapePage skips posts missing an id, a date or a title`() {
        val json =
            """
            [{"link":"https://larkberlin.com/event/a/","date":"2026-09-09T19:00:00","title":{"rendered":"No id"},"acf":{}},
             {"id":5,"date":"not-a-date","title":{"rendered":"Bad date"},"acf":{}},
             {"id":6,"date":"2026-09-09T19:00:00","title":{"rendered":"   "},"acf":{}},
             {"id":7,"link":"https://larkberlin.com/event/k/","date":"2026-09-09T19:00:00","title":{"rendered":"Keeper"},"acf":{}}]
            """.trimIndent()

        val parsed = scraper.scrapePage(json).entries.map { it.event }

        parsed.map { it.sourceId } shouldContainExactly listOf("lark:7")
        parsed.single().title shouldBe "Keeper"
    }

    @Test
    fun `scrapePage returns an empty page for an unparseable or non-array body`() {
        scraper.scrapePage("not json").entries shouldHaveSize 0
        scraper.scrapePage("""{"code":"rest_no_route"}""").entries shouldHaveSize 0
        scraper.scrapePage("not json").postCount shouldBe 0
    }

    @Test
    fun `parseMedia degrades to an empty map for a malformed body`() {
        scraper.parseMedia("not json").size shouldBe 0
        scraper.parseMedia("""{"code":"rest_forbidden"}""").size shouldBe 0
    }

    private val fitzroy: List<ScrapedEvent> by lazy {
        val fitzroyClock = Clock.fixed(LocalDate.of(2026, 10, 1).atStartOfDay(BERLIN).toInstant(), BERLIN)
        Bogen47ApiScraper(EventSource.FITZROY, "https://fitzroy-berlin.de/events/", emptyMap(), fitzroyClock)
            .scrapePage(fixtureText("bogen47/fitzroy-events.json"))
            .entries
            .map { it.event }
    }

    @Test
    fun `parses Fitzroy's upcoming nights from the same theme`() {
        // 100 posts, newest first; seven are on or after the capture day.
        fitzroy shouldHaveSize 7
        fitzroy.map { it.eventType }.distinct() shouldContainExactly listOf(EventType.PARTY.name)

        val night = fitzroy.first { it.title == "SLANG with Shy One, IG Culture & NothingDoing" }
        night.eventDate shouldBe LocalDate.of(2026, 10, 30)
        night.doorsTime shouldBe LocalTime.of(22, 0)
        night.sourceId shouldBe "fitzroy:5060"
        night.sourceUrl shouldBe "https://fitzroy-berlin.de/event/slang-with-shy-one-ig-culture-nothingdoing/"
        night.ticketUrl shouldBe "https://fr.ra.co/events/2533576"
        night.description.shouldNotBeNull() shouldContain "London OG Shy One"
    }

    @Test
    fun `drops a description that only says TBA`() {
        fitzroy.first { it.title == "Essential Delights" }.description.shouldBeNull()
    }

    @Test
    fun `splits an organiser field into its promoters`() {
        organizers("Homebound Music, BANDU, Bedroomdisco and FluxFM") shouldBe listOf("Homebound Music", "BANDU", "Bedroomdisco", "FluxFM")
        organizers(" Rausgegangen, Bedroomdisco and FluxFM") shouldBe listOf("Rausgegangen", "Bedroomdisco", "FluxFM")
        organizers("Fitzroy x LARK x Keep Hush Berlin x Ouch Berlin") shouldBe listOf("Fitzroy", "LARK", "Keep Hush Berlin", "Ouch Berlin")
        organizers("Greyzone Concerts") shouldBe listOf("Greyzone Concerts")
        organizers(null) shouldBe emptyList()
    }

    @Test
    fun `credits Fitzroy's crews from a pair title, and leaves LARK's credits alone`() {
        // #5080: Fitzroy leaves its organiser field empty; LARK fills it, so LARK reads no title.
        fitzroy.single { it.title == "Dissident x Miss Dreamz" }.promoters shouldBe listOf("Dissident", "Miss Dreamz")

        val asLark =
            Bogen47ApiScraper(
                EventSource.LARK,
                "https://lark.berlin/events/",
                emptyMap(),
                Clock.fixed(LocalDate.of(2026, 10, 1).atStartOfDay(BERLIN).toInstant(), BERLIN)
            ).scrapePage(fixtureText("bogen47/fitzroy-events.json"))
                .entries
                .map { it.event }
        asLark.single { it.title == "Dissident x Miss Dreamz" }.promoters shouldBe emptyList()
    }
}
