package de.norm.events.scraper.insel

import de.norm.events.common.BERLIN
import de.norm.events.event.ArtistRole
import de.norm.events.event.EventStatus
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.dateTitleId
import de.norm.events.scraper.fixtureText
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.kotest.matchers.string.shouldStartWith
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime

/**
 * Unit tests for [InselApiScraper].
 *
 * Driven by the venue's real Gatsby static-query artefact, trimmed to the 39 upcoming events plus
 * the last two past ones (the live artefact carries the whole archive back to 2022 — 444 events —
 * and its responsive `srcSet` strings, none of which the parser reads). A fixed [Clock] pins the
 * past-event cutoff so the fixture stays deterministic.
 *
 * The fixture already covers the shapes that matter: separate and collapsed doors/start billings,
 * the `19 Uhr` spelling without minutes and the `20,00 Uhr` comma typo, a free Sunday matinée, a
 * sold-out show marked in both the title and the prose, a closed private function, three title
 * frames (`w/`, `•`, a plain act name), country tags on act names, three support-billing spellings,
 * a poetry slam, and two events whose description prints a date months off their real one.
 */
class InselApiScraperTest {
    private val scraper = InselApiScraper(Clock.fixed(Instant.parse("2026-08-06T09:00:00Z"), BERLIN))
    private val sourceUrl = "https://www.inselberlin.de/"
    private lateinit var events: List<ScrapedEvent>

    @BeforeEach
    fun setUp() {
        events = scraper.scrape(fixtureText("insel/insel-events.json"), sourceUrl)!!
    }

    @Test
    fun `drops the archive and keeps only upcoming events`() {
        events shouldHaveSize 39
        events.first().eventDate shouldBe LocalDate.of(2026, 8, 9)
        events.last().eventDate shouldBe LocalDate.of(2027, 1, 22)
    }

    @Test
    fun `parses every field of a promoted concert`() {
        val polica = events.single { it.title == "Internal Bleeding (US)" }
        polica.eventDate shouldBe LocalDate.of(2026, 8, 20)
        polica.doorsTime shouldBe LocalTime.of(19, 0)
        polica.startTime shouldBe LocalTime.of(20, 0)
        polica.eventType shouldBe "CONCERT"
        polica.sourceUrl shouldBe sourceUrl
        polica.sourceId shouldBe "insel:2026-08-20-internal-bleeding-us"
        polica.ticketUrl!! shouldContain "atokberlin.stager.co/shop/default/events/111656142"
        polica.imageUrl!! shouldContain "datocms-assets.com"
        polica.promoters shouldContainExactly listOf("ATOK")
        polica.free shouldBe false
        polica.soldOut shouldBe false
        polica.status shouldBe "SCHEDULED"
        // The country tag is provenance, not part of the act's name — the title keeps it, the artist does not.
        polica.artists shouldContainExactly listOf(ScrapedArtist("Internal Bleeding", ArtistRole.HEADLINER, titleDerived = true))
        // The venue publishes no prices at all.
        polica.pricePresale.shouldBeNull()
        polica.priceBoxOffice.shouldBeNull()
        polica.priceNote.shouldBeNull()
        polica.genre.shouldBeNull()
    }

    @Test
    fun `strips the metadata lines the fields already carry out of the description`() {
        val polica = events.single { it.title == "Internal Bleeding (US)" }
        // The description is nothing but the promoter, act, date, times and ticket call to action.
        polica.description.shouldBeNull()

        // Bound once: `shouldNotBeNull()` smart-casts, so repeating `!!` per assertion only earns
        // an "unnecessary non-null assertion" warning.
        val y2kDescription = events.single { it.title == "Y2K Nostalgia Soundtrack" }.description.shouldNotBeNull()
        y2kDescription shouldContain "BERLIN NU-WAVE"
        y2kDescription shouldNotContain "Einlass"
        y2kDescription shouldNotContain "TICKETS GIBT ES HIER"
        y2kDescription shouldNotContain "ATOK prs."
    }

    @Test
    fun `drops a misspelled act line and a closing list of tour dates with its heading (events 20028 and 20030)`() {
        fun description(
            name: String,
            html: String
        ) = scraper
            .scrape(
                """{"data":{"allDatoCmsEvent":{"edges":[{"node":{"slug":"x","name":"$name","time":"2027-04-07T19:00:00+02:00","description":"$html"}}]}}}""",
                sourceUrl
            ).shouldNotBeNull()
            .single()
            .description
            .shouldNotBeNull()

        description("Dubinski", "<p>Dubinksi (UK)<br>Fierce, melodic, and unflinchingly honest.</p>") shouldBe "Fierce, melodic, and unflinchingly honest."
        // Event 16272: another act's line stays.
        description("Von Grammbusch", "<p>Please Madame (AT)<br>Die Band kommt.</p>") shouldBe "Please Madame (AT)\nDie Band kommt."
        description(
            "Rob Lynch",
            "<p>Im April 2027 geht Rob Lynch erneut solo auf Tour.</p><p>ROB LYNCH – Live 2027<br>05.04. Langenberg, KGB<br>" +
                "06.04. Hamburg, Betty<br>07.04. Berlin, Kulturhaus Insel</p>"
        ) shouldBe "Im April 2027 geht Rob Lynch erneut solo auf Tour."
        // Event 11157: a credit above the dates is no heading.
        description(
            "Siiga",
            "<p>Die Band kommt.</p><p>Präsentiert von Homebound Music &amp; BANDUP<br>19.05.2027 DE-Berlin, Kulturhaus Insel<br>" +
                "20.05.2027 DE-Frankfurt, Ponyhof<br>21.05.2027 NL-Venlo, Grens werk</p>"
        ) shouldBe "Die Band kommt.\nPräsentiert von Homebound Music & BANDUP"
    }

    @Test
    fun `drops a line that is a bare date and keeps a tour-date line that names a place`() {
        // Event 17403's first paragraph; the tour dates are events 11157 and 14884.
        val json =
            """
            {"data":{"allDatoCmsEvent":{"edges":[{"node":{"slug":"x","name":"Noah Derksen","time":"2027-04-13T19:00:00+02:00",
              "description":"<p><strong>Wildfire Music prs.<strong><br></strong>Noah Derksen (CAN)<br>13.04.2027<br>Einlass 19.00 Uhr<br>Beginn 20.00 Uhr</strong></p><p>Noah Derksen zählt zu den markantesten Stimmen Kanadas.</p><p>Di., 13.04.27<br>Dienstag 13.04.<br>19.05.2027 DE-Berlin, Kulturhaus Insel<br>01.02. - Eschweiler, Rio</p>"}}]}}}
            """.trimIndent()
        val description =
            scraper
                .scrape(json, sourceUrl)
                .shouldNotBeNull()
                .single()
                .description
                .shouldNotBeNull()
        description shouldBe "Noah Derksen zählt zu den markantesten Stimmen Kanadas.\n19.05.2027 DE-Berlin, Kulturhaus Insel\n01.02. - Eschweiler, Rio"
    }

    @Test
    fun `takes the date only from the node instant, never from the stale prose`() {
        // Both descriptions print a date months away from the event's real one.
        events.single { it.title == "Insel Slam" }.eventDate shouldBe LocalDate.of(2026, 8, 26)
        events.single { it.title == "George JR" }.eventDate shouldBe LocalDate.of(2026, 10, 1)
    }

    @Test
    fun `uses the node time as the start when the venue bills no doors`() {
        val sameen = events.single { it.title == "Sameen Qasim" }
        sameen.doorsTime.shouldBeNull()
        sameen.startTime shouldBe LocalTime.of(16, 0)
        sameen.free shouldBe true
        sameen.promoters shouldContainExactly listOf("Kulturalarm")
        // A free matinée has no ticket shop; the only link in the blurb is a YouTube video.
        sameen.ticketUrl.shouldBeNull()
    }

    @Test
    fun `reads the minute-less and comma-typo time spellings`() {
        // "Einlass: 19 Uhr" / "Beginn: 20 Uhr"
        val marlin = events.single { it.title == "Marlin Beach" }
        marlin.doorsTime shouldBe LocalTime.of(19, 0)
        marlin.startTime shouldBe LocalTime.of(20, 0)
        // "Beginn 20,00 Uhr"
        val troops = events.single { it.title == "The Troops Of Doom" }
        troops.startTime shouldBe LocalTime.of(20, 0)
    }

    @Test
    fun `marks a sold-out show and strips the marker from title and identity`() {
        val deadPhoenix = events.single { it.eventDate == LocalDate.of(2026, 12, 5) }
        deadPhoenix.title shouldBe "Dead Phoenix - BERLIN"
        deadPhoenix.soldOut shouldBe true
        deadPhoenix.sourceId shouldBe "insel:2026-12-05-dead-phoenix-berlin"
    }

    @Test
    fun `strips the German sold-out prefix from the title and the artist`() {
        val german = fixtureText("insel/insel-events.json").replace("!!SOLD OUT!! Dead Phoenix", "!!AUSVERKAUFT!! Dead Phoenix")
        val deadPhoenix = scraper.scrape(german, sourceUrl)!!.single { it.eventDate == LocalDate.of(2026, 12, 5) }
        deadPhoenix.title shouldBe "Dead Phoenix - BERLIN"
        deadPhoenix.soldOut shouldBe true
        deadPhoenix.artists.none { it.name.contains("ausverkauft", ignoreCase = true) } shouldBe true
    }

    @Test
    fun `imports a closed private function without minting it as an artist`() {
        val closed = events.single { it.title.startsWith("Sommerfest") }
        closed.eventType shouldBe "OTHER"
        closed.artists.shouldBeEmpty()
        // An all-day entry carries no meaningful clock time.
        closed.doorsTime.shouldBeNull()
        closed.startTime.shouldBeNull()
        closed.description!! shouldContain "Firmenfeier geschlossen"
    }

    @Test
    fun `unpacks a w-slash billing into its acts rather than storing the night's name`() {
        val riot = events.single { it.title.startsWith("RIOT ON THE ISLAND") }
        riot.artists shouldContainExactly
            listOf(
                ScrapedArtist("Them Spirals", ArtistRole.HEADLINER, titleDerived = true),
                ScrapedArtist("Painted Lox's", ArtistRole.HEADLINER, titleDerived = true),
                ScrapedArtist("AK In Control", ArtistRole.HEADLINER, titleDerived = true)
            )
    }

    @Test
    fun `takes the first bullet segment of a title as the act`() {
        val juneCoco = events.single { it.title.startsWith("June Cocó") }
        juneCoco.artists shouldContainExactly listOf(ScrapedArtist("June Cocó", ArtistRole.HEADLINER, titleDerived = true))
    }

    @Test
    fun `splits a co-billed title and strips the country tags`() {
        val graupause = events.single { it.eventDate == LocalDate.of(2026, 9, 18) }
        graupause.title shouldBe "Graupause (DE) + Waarz Up (Bln)"
        graupause.artists shouldContainExactly
            listOf(
                ScrapedArtist("Graupause", ArtistRole.HEADLINER, titleDerived = true),
                ScrapedArtist("Waarz Up", ArtistRole.HEADLINER, titleDerived = true)
            )
        graupause.promoters shouldContainExactly listOf("Punkfilmfestival Berlin")
    }

    @Test
    fun `bills only the acts of a style-and-city title and stores the style as the genre`() {
        val event = single("HKSPK (DE) + ALKHEMIA (FR) + MY LAMENT (BE)  / Black & Doom Metal / Berlin")
        event.artists.map { it.name } shouldContainExactly listOf("HKSPK", "ALKHEMIA", "MY LAMENT")
        event.genre shouldBe "Black & Doom Metal"
        event.title shouldBe "HKSPK (DE) + ALKHEMIA (FR) + MY LAMENT (BE) / Black & Doom Metal / Berlin"
    }

    @Test
    fun `keeps a two-segment slash co-bill as two acts and names no genre`() {
        val event = single("Graupause / Waarz Up")
        event.artists.map { it.name } shouldContainExactly listOf("Graupause", "Waarz Up")
        event.genre.shouldBeNull()
    }

    @Test
    fun `keeps a three-act slash co-bill whose last act is not a place`() {
        val event = single("Them Spirals / Painted Lox / AK In Control")
        event.artists.map { it.name } shouldContainExactly listOf("Them Spirals", "Painted Lox", "AK In Control")
        event.genre.shouldBeNull()
    }

    @Test
    fun `bills the acts after a dashed night's with`() {
        // Event 12704.
        single("Fire On The Island - Grateful Nights with Barko Waltz and Blueroomess").artists.map { it.name } shouldContainExactly
            listOf("Barko Waltz", "Blueroomess")
    }

    @Test
    fun `drops the series of the credited promoter in front of the act`() {
        // Event 17633.
        val event = credited("All Rooms SOMMERINSEL: Olli Schulz & Band", "All Rooms prs.")
        event.artists shouldContainExactly listOf(ScrapedArtist("Olli Schulz", ArtistRole.HEADLINER, titleDerived = true))
        event.promoters shouldContainExactly listOf("All Rooms")
        event.title shouldBe "All Rooms SOMMERINSEL: Olli Schulz & Band"
    }

    @Test
    fun `matches the credited promoter in any case and spelling of the credit`() {
        credited("ALL ROOMS Sommerinsel: Olli Schulz", "All Rooms präsentiert:").artists.map { it.name } shouldContainExactly listOf("Olli Schulz")
        credited("All Rooms prs. SOMMERINSEL: Olli Schulz", "ALL ROOMS presents").artists.map { it.name } shouldContainExactly listOf("Olli Schulz")
        credited("All Rooms: Olli Schulz", "All Rooms prs.").artists.map { it.name } shouldContainExactly listOf("Olli Schulz")
    }

    @Test
    fun `keeps a colon title whole when no promoter is credited or the credit is another`() {
        single("SOMMERINSEL: Olli Schulz").artists.map { it.name } shouldContainExactly listOf("SOMMERINSEL: Olli Schulz")
        credited("All Rooms SOMMERINSEL: Olli Schulz", "ATOK prs.").artists.map { it.name } shouldContainExactly listOf("All Rooms SOMMERINSEL: Olli Schulz")
        // The credited name has to end where a word ends: `All` is not the start of `Allstars`.
        credited("Allstars Night: Olli Schulz", "All prs.").artists.map { it.name } shouldContainExactly listOf("Allstars Night: Olli Schulz")
    }

    @Test
    fun `drops only the series up to the first colon when the act has its own`() {
        credited("All Rooms SOMMERINSEL: Bilderbuch: Gelb", "All Rooms prs.").artists.map { it.name } shouldContainExactly listOf("Bilderbuch: Gelb")
    }

    private fun credited(
        name: String,
        credit: String
    ): ScrapedEvent {
        val json =
            """{"data":{"allDatoCmsEvent":{"edges":[{"node":{"slug":"x","name":"$name","time":"2026-10-12T20:00:00+02:00","description":"<p>$credit</p>"}}]}}}"""
        return scraper.scrape(json, sourceUrl).shouldNotBeNull().single()
    }

    @Test
    fun `drops a workshop, a participation format`() {
        // Event 16041.
        val json =
            """{"data":{"allDatoCmsEvent":{"edges":[{"node":{"slug":"x","name":"My First Groove - Schlagzeug Workshop für Kinder (Englisch)","time":"2027-04-03T11:00:00+02:00"}}]}}}"""
        scraper.scrape(json, sourceUrl).shouldNotBeNull().shouldBeEmpty()
    }

    private fun single(name: String): ScrapedEvent {
        val json = """{"data":{"allDatoCmsEvent":{"edges":[{"node":{"slug":"x","name":"$name","time":"2026-10-12T20:00:00+02:00"}}]}}}"""
        return scraper.scrape(json, sourceUrl).shouldNotBeNull().single()
    }

    @Test
    fun `bills the ensemble of a WER line in place of the programme title`() {
        val stimmen = events.single { it.title.startsWith("STIMMEN DER FREIHEIT") }
        stimmen.artists shouldContainExactly listOf(ScrapedArtist("Lysistrata Chamber Collective", ArtistRole.HEADLINER))
    }

    @Test
    fun `splits the names of a WER line on semicolons and commas and drops the non-artists`() {
        val json =
            """
            {"data":{"allDatoCmsEvent":{"edges":[{"node":{"slug":"x","name":"Liederabend","time":"2026-10-12T20:00:00+02:00",
              "description":"<p>///WER: Interpreten: Anna Holm (Sopran); Ben Kurz, TBA.</p><p>Support: Cleo Marx</p>"}}]}}}
            """.trimIndent()
        scraper
            .scrape(json, sourceUrl)
            .shouldNotBeNull()
            .single()
            .artists shouldContainExactly
            listOf(
                ScrapedArtist("Anna Holm", ArtistRole.HEADLINER),
                ScrapedArtist("Ben Kurz", ArtistRole.HEADLINER),
                ScrapedArtist("Cleo Marx", ArtistRole.SUPPORT)
            )
    }

    @Test
    fun `bills every band of a LINEUP block, the ones the title does not name as support`() {
        // Event 4649, in the venue's Facebook markup: `<br class="html-br">` between the bands.
        val json =
            """
            {"data":{"allDatoCmsEvent":{"edges":[{"node":{"slug":"x","name":"The Risen Dread & Syridas | When Death Comes From Above Tour | Berlin",
              "time":"2026-10-30T19:00:00+01:00",
              "description":"<div>ATOK prs.<br><strong>The Risen Dread (IE) &amp; Syridas (CZ)</strong><br>Einlass 19.00 Uhr</div><div>Get down early!<br class=\"html-br\"><span><img alt=\"🔥\"></span> LINEUP:<br class=\"html-br\">The Risen Dread (Death/Groove Metal - Ireland)<br class=\"html-br\">Syridas (Melodic Death Metal - Czech Republic)<br class=\"html-br\">Sokomb (Progressive Melodic Death Metal - Germany)</div><div>ABOUT THE BANDS:<br class=\"html-br\">The Risen Dread: Delivering a massive wall of sound.</div>"}}]}}}
            """.trimIndent()
        scraper
            .scrape(json, sourceUrl)
            .shouldNotBeNull()
            .single()
            .artists shouldContainExactly
            listOf(
                ScrapedArtist("The Risen Dread", ArtistRole.HEADLINER),
                ScrapedArtist("Syridas", ArtistRole.HEADLINER),
                ScrapedArtist("Sokomb", ArtistRole.SUPPORT)
            )
    }

    @Test
    fun `reads a support billing in both of the venue's colon spellings`() {
        val feePenafiel = events.single { it.title == "Fee Penafiel" }
        feePenafiel.subtitle shouldBe "+ support: Karwendel"
        feePenafiel.artists shouldContainExactly
            listOf(
                ScrapedArtist("Fee Penafiel", ArtistRole.HEADLINER, titleDerived = true),
                ScrapedArtist("Karwendel", ArtistRole.SUPPORT)
            )

        val dieWeiteren = events.single { it.title == "Die Weiteren Aussichten" }
        dieWeiteren.artists shouldContainExactly
            listOf(
                ScrapedArtist("Die Weiteren Aussichten", ArtistRole.HEADLINER, titleDerived = true),
                ScrapedArtist("Alles Karo", ArtistRole.SUPPORT)
            )

        // Run together with the act's name on one line, which the marker still finds.
        events.single { it.title == "Marlin Beach" }.artists shouldContainExactly
            listOf(
                ScrapedArtist("Marlin Beach", ArtistRole.HEADLINER, titleDerived = true),
                ScrapedArtist("Mellow Ma", ArtistRole.SUPPORT)
            )
    }

    @Test
    fun `splits a support billing on the middle dot`() {
        // Event 17392: two support acts joined by `·`, once stored as one fused act.
        val json =
            """
            {"data":{"allDatoCmsEvent":{"edges":[{"node":{"slug":"x","name":"Crystallion","time":"2026-12-12T19:00:00+01:00",
              "description":"<p>Support: Don't Drop The Sword · Solar System</p>"}}]}}}
            """.trimIndent()
        val event = scraper.scrape(json, sourceUrl).shouldNotBeNull().single()
        event.subtitle shouldBe "Support: Don't Drop The Sword · Solar System"
        event.artists shouldContainExactly
            listOf(
                ScrapedArtist("Crystallion", ArtistRole.HEADLINER, titleDerived = true),
                ScrapedArtist("Don't Drop The Sword", ArtistRole.SUPPORT),
                ScrapedArtist("Solar System", ArtistRole.SUPPORT)
            )
    }

    @Test
    fun `types a poetry slam as a reading and bills no artist for it`() {
        val slam = events.single { it.title == "Insel Slam" }
        slam.eventType shouldBe "READING"
        slam.artists.shouldBeEmpty()
        slam.promoters shouldContainExactly listOf("Kunst&Krawall")
    }

    @Test
    fun `types an event by its CMS category, and by its title where the category holds the event's name`() {
        val json =
            """
            {"data":{"allDatoCmsEvent":{"edges":[
              {"node":{"slug":"a","name":"Fliegende Haie","time":"2026-09-01T20:00:00+02:00","eventType":{"eventType":"Konzert"}}},
              {"node":{"slug":"b","name":"Abend der Worte","time":"2026-09-02T20:00:00+02:00","eventType":{"eventType":"Lesung"}}},
              {"node":{"slug":"c","name":"Night Teacher","time":"2026-09-03T20:00:00+02:00","eventType":{"eventType":"Night Teacher"}}},
              {"node":{"slug":"d","name":"Insel Slam","time":"2026-09-04T20:00:00+02:00","eventType":{"eventType":"Insel Slam"}}},
              {"node":{"slug":"e","name":"Rock for Cure","time":"2026-09-05T20:00:00+02:00","eventType":{"eventType":"Benefiz-Konzert"}}},
              {"node":{"slug":"f","name":"Firmen-Event","time":"2026-09-06T20:00:00+02:00","eventType":{"eventType":"Party"}}}
            ]}}}
            """.trimIndent()
        val types = scraper.scrape(json, sourceUrl).shouldNotBeNull().associate { it.title to it.eventType }
        types shouldBe
            mapOf(
                "Fliegende Haie" to "CONCERT",
                "Abend der Worte" to "READING",
                "Night Teacher" to "CONCERT",
                "Insel Slam" to "READING",
                "Rock for Cure" to "CONCERT",
                "Firmen-Event" to "OTHER"
            )
    }

    @Test
    fun `reads the ticket link by its anchor text, not its host`() {
        // Every shop is a different host; the emoji-wrapped call to action is found the same way.
        val aoxo = events.first { it.title == "AoxoToxoA (CH)" }
        aoxo.ticketUrl shouldBe "https://www.tickettailor.com/events/gratefultrips/2097651"
        aoxo.artists shouldContainExactly listOf(ScrapedArtist("AoxoToxoA", ArtistRole.HEADLINER, titleDerived = true))
        events.single { it.title == "Jive Mother Mary" }.ticketUrl!! shouldContain "dice.fm"
    }

    @Test
    fun `gives every event a source id prefixed with the enum value`() {
        events.all { it.sourceId.startsWith("insel:") } shouldBe true
        events.map { it.sourceId }.toSet() shouldHaveSize events.size
    }

    @Test
    fun `returns null for a static query that is not the programme`() {
        // A sibling query publishes the same collection projected down to bare dates and categories.
        scraper.scrape(fixtureText("insel/insel-dates-only.json"), sourceUrl).shouldBeNull()
        scraper.scrape("""{"data":{"datoCmsFooter":{"address":"…"}}}""", sourceUrl).shouldBeNull()
        scraper.scrape("not json at all", sourceUrl).shouldBeNull()
    }

    @Test
    fun `returns an empty list for the programme query with no events`() {
        scraper.scrape("""{"data":{"allDatoCmsEvent":{"edges":[]}}}""", sourceUrl).shouldNotBeNull().shouldBeEmpty()
    }

    @Test
    fun `skips an event with no name or no parseable time`() {
        val json =
            """
            {"data":{"allDatoCmsEvent":{"edges":[
              {"node":{"slug":"x","name":"Real Act","time":"2026-09-01T20:00:00+02:00"}},
              {"node":{"slug":"x","name":"  ","time":"2026-09-02T20:00:00+02:00"}},
              {"node":{"slug":"x","name":"No Date","time":"soon"}}
            ]}}}
            """.trimIndent()
        val parsed = scraper.scrape(json, sourceUrl).shouldNotBeNull()
        parsed shouldHaveSize 1
        parsed[0].title shouldBe "Real Act"
        parsed[0].startTime shouldBe LocalTime.of(20, 0)
    }

    // "[English below]" points, "// ENGLISH VERSION" cuts (#330).
    @Test
    fun `cuts a description at its English heading and drops the pointer from the title line`() {
        val dead =
            events.single { it.sourceId == "insel:2026-10-16-aoxotoxoa-ch" }.toEventEntity(
                venueId = 1L,
                venueSlug = "kulturhaus-insel",
                eventSourceId = 1L
            )

        val german = dead.description.shouldNotBeNull()
        german shouldStartWith "Grateful Dead Revival\nAoxoToxoA: Truckin' Cross Germany\nDie US-Amerikanische Band Grateful Dead"
        german shouldNotContain "English"
        dead.descriptionAlt.shouldNotBeNull() shouldStartWith "The American band the Grateful Dead was unlike any other"
    }

    @Test
    fun `stores each show of a Doppelkonzert as its own row, sold out per show`() {
        // Event 4990: `Konzert 1 (Tickets siehe unten!)` at 13:30, `Konzert 2 (ausverkauft!)` at 17:00 (#6516).
        val page = scraper.eventPage(fixtureText("insel/insel-detail-13-12-2026-dyse-family-friends-all-ages-0-99.json")).shouldNotBeNull()
        val node = InselEventNode(name = "DŸSE - Family & Friends - All Ages 0-99", slug = "dyse", time = "2026-12-13T13:00:00+01:00")
        val shows = scraper.event(node.withPage(page), sourceUrl)

        shows shouldHaveSize 2
        val (first, second) = shows
        val nightId = EventSource.INSEL.dateTitleId(LocalDate.of(2026, 12, 13), "DŸSE - Family & Friends - All Ages 0-99")
        first.sourceId shouldBe nightId
        first.doorsTime shouldBe LocalTime.of(13, 0)
        first.startTime shouldBe LocalTime.of(13, 30)
        first.soldOut shouldBe false
        second.sourceId shouldBe "$nightId-1700"
        second.eventDate shouldBe LocalDate.of(2026, 12, 13)
        second.doorsTime shouldBe LocalTime.of(16, 0)
        second.startTime shouldBe LocalTime.of(17, 0)
        second.soldOut shouldBe true
        second.ticketUrl shouldBe first.ticketUrl
        second.artists shouldBe first.artists
    }

    @Test
    fun `keeps a single sold-out show one row`() {
        val night = doubleBill("Einlass 19.00 Uhr<br>Beginn 20.00 Uhr<br>AUSVERKAUFT").single()
        night.soldOut shouldBe true
        night.sourceId shouldBe "insel:2026-12-13-the-act"
    }

    @Test
    fun `marks every show sold out when the notice stands outside every block`() {
        val shows = doubleBill("Beide Konzerte ausverkauft!<br>Konzert 1<br>Beginn 18.00 Uhr<br>Konzert 2<br>Beginn 21.00 Uhr<br>Mehr Prosa")
        shows.map { it.soldOut } shouldContainExactly listOf(true, true)
    }

    @Test
    fun `counts a sold-out notice in the prose below the last show for every show`() {
        val shows = doubleBill("Show 1<br>Beginn 18.00 Uhr<br>Show 2<br>Beginn 21.00 Uhr<br>Die Matinee am Sonntag ist ausverkauft.")
        shows.map { it.soldOut } shouldContainExactly listOf(true, true)
    }

    @Test
    fun `dates a later show that starts before the first on the next day`() {
        val shows = doubleBill("Konzert 1 Einlass 21.00 Uhr Beginn 22.00 Uhr<br>Konzert 2 Einlass 00.15 Uhr Beginn 00.30 Uhr")
        shows.map { it.eventDate } shouldContainExactly listOf(LocalDate.of(2026, 12, 13), LocalDate.of(2026, 12, 14))
        shows.map { it.sourceId } shouldContainExactly listOf("insel:2026-12-13-the-act", "insel:2026-12-13-the-act-0030")
    }

    @Test
    fun `keys a show that bills only doors by its doors time`() {
        val shows = doubleBill("Konzert 1<br>Beginn 18.00 Uhr<br>Konzert 2<br>Einlass 20.30 Uhr")
        shows.map { it.sourceId } shouldContainExactly listOf("insel:2026-12-13-the-act", "insel:2026-12-13-the-act-2030")
        shows[1].startTime.shouldBeNull()
    }

    @Test
    fun `keeps one row when a show has no time of its own or two shows share one`() {
        doubleBill("Konzert 1<br>Beginn 18.00 Uhr<br>Konzert 2<br>Mehr Prosa") shouldHaveSize 1
        doubleBill("Konzert 1<br>Beginn 18.00 Uhr<br>Konzert 2<br>Beginn 18.00 Uhr") shouldHaveSize 1
    }

    @Test
    fun `splits a long title with its key unchanged for the first show`() {
        val title = "All Rooms SOMMERINSEL: " + "Ein sehr langer Titel mit vielen Worten ".repeat(6).trim()
        val shows = doubleBill("Konzert 1<br>Beginn 18.00 Uhr<br>Konzert 2<br>Beginn 21.00 Uhr", title)
        shows.map { it.title }.toSet() shouldContainExactly setOf(title)
        shows[0].sourceId shouldBe EventSource.INSEL.dateTitleId(LocalDate.of(2026, 12, 13), title)
        shows[1].sourceId shouldBe "${shows[0].sourceId}-2100"
    }

    @ParameterizedTest
    @CsvSource(
        "The Act, SCHEDULED",
        "ABGESAGT: The Act, CANCELLED",
        "VERSCHOBEN: The Act, POSTPONED",
        "VENUE ÄNDERUNG: The Act, RELOCATED"
    )
    fun `gives every show the status its title carries`(
        title: String,
        status: EventStatus
    ) {
        doubleBill("Konzert 1<br>Beginn 18.00 Uhr<br>Konzert 2<br>Beginn 21.00 Uhr", title)
            .map { it.toEventEntity(venueId = 1L, venueSlug = "kulturhaus-insel", eventSourceId = 1L).status } shouldContainExactly
            listOf(status.name, status.name)
    }

    /** The events of one night on 13.12.2026 whose description is [html]. */
    private fun doubleBill(
        html: String,
        title: String = "The Act"
    ): List<ScrapedEvent> = scraper.event(InselEventNode(name = title, slug = "x", time = "2026-12-13T18:00:00+01:00", description = "<p>$html</p>"), sourceUrl)
}
