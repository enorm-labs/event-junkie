package de.norm.events.scraper.admiralspalast

import de.norm.events.common.stripMarkupOrNull
import de.norm.events.event.ArtistRole
import de.norm.events.event.EventStatus
import de.norm.events.event.EventType
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.fixtureDocument
import de.norm.events.scraper.paragraphText
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.collections.shouldNotBeEmpty
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.kotest.matchers.string.shouldStartWith
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.MethodSource
import org.junit.jupiter.params.provider.ValueSource
import java.time.LocalDate
import java.time.LocalTime

/**
 * Unit tests for [AdmiralspalastDetailPageScraper] against saved production pages: a two-night run,
 * a rescheduled production carrying both of the venue's opposite-meaning notes, and a single night.
 */
class AdmiralspalastDetailPageScraperTest {
    private val scraper = AdmiralspalastDetailPageScraper()

    private fun scrape(
        fixture: String,
        slug: String,
        category: String? = null
    ): List<ScrapedEvent> {
        val url = "https://www.admiralspalast.theater/veranstaltung/$slug.html"
        return scraper.scrape(fixtureDocument("admiralspalast/$fixture", url), url, category)
    }

    @Test
    fun `turns each performance of a run into its own event`() {
        val events = scrape("admiralspalast-detail-abba.html", "abba-gold-the-concert-show-emotion")
        events shouldHaveSize 2
        events.map { it.eventDate } shouldBe listOf(LocalDate.of(2027, 1, 25), LocalDate.of(2027, 1, 26))
        // The date and the start time together distinguish one performance from another.
        events.map { it.sourceId } shouldBe
            listOf(
                "admiralspalast:abba-gold-the-concert-show-emotion-2027-01-25-1930",
                "admiralspalast:abba-gold-the-concert-show-emotion-2027-01-26-1930"
            )
    }

    @Test
    fun `gives a matinee and its evening show separate identities`() {
        // The house plays Mamma Mia twice on a Saturday and twice again on the Sunday, each
        // performance with its own ticket link. Keyed on the date alone they collided on
        // `event.source_id`, which is UNIQUE — so the matinee was dropped before it ever reached
        // the database and the app showed one show a day where the venue sells two.
        val events = scrape("admiralspalast-detail-matinee.html", "mamma-mia-das-original-musical")

        val saturday = events.filter { it.eventDate == LocalDate.of(2027, 9, 18) }
        saturday.map { it.startTime } shouldBe listOf(LocalTime.of(14, 30), LocalTime.of(19, 30))
        saturday.map { it.sourceId } shouldBe
            listOf(
                "admiralspalast:mamma-mia-das-original-musical-2027-09-18-1430",
                "admiralspalast:mamma-mia-das-original-musical-2027-09-18-1930"
            )

        // Every id in the run is distinct — the property that actually matters, since a repeat
        // silently costs a performance rather than failing.
        events.map { it.sourceId }.toSet() shouldHaveSize events.size
    }

    @Test
    fun `reads the fields the venue publishes for a performance`() {
        val event = scrape("admiralspalast-detail-abba.html", "abba-gold-the-concert-show-emotion", "Show").first()
        event.title shouldBe "ABBA Gold - The Concert Show #Emotion"
        event.startTime shouldBe LocalTime.of(19, 30)
        event.eventType shouldBe EventType.SHOW.name
        // The category drives the type only — it names a staging format, not a musical style.
        event.genre shouldBe null
        event.status shouldBe EventStatus.SCHEDULED.name
        event.ticketUrl.shouldNotBeNull().shouldStartWith("https://www.eventim.de/")
        event.imageUrl.shouldNotBeNull().shouldStartWith("https://www.admiralspalast.theater/assets/images/")
        // The venue publishes no prices anywhere — tickets are sold on Eventim.
        event.pricePresale shouldBe null
        event.priceBoxOffice shouldBe null
        // "Veranstalter: Concertbüro Zahlmann GmbH", printed once for the production (#1532).
        event.promoters shouldBe listOf("Concertbüro Zahlmann GmbH")
    }

    @Test
    fun `every night of a run carries the production's promoter`() {
        val events = scrape("admiralspalast-detail-matinee.html", "mamma-mia")
        events.map { it.promoters }.distinct() shouldBe listOf(listOf("Live Nation GmbH"))
    }

    @Test
    fun `every night of a run carries the production's blurb`() {
        val events = scrape("admiralspalast-detail-matinee.html", "mamma-mia")
        val description =
            events
                .map { stripMarkupOrNull(it.description) }
                .distinct()
                .single()
                .shouldNotBeNull()
        description shouldStartWith "Die Magie von MAMMA MIA! Live!"
        description shouldContain "Das sensationelle Feel-Good-Musical MAMMA MIA!"
        // Each paragraph is its own line.
        description.lines().size shouldBeGreaterThan 1
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("pagesWithAnAdmissionNotice")
    fun `leaves the house's admission notice out of the blurb`(
        fixture: String,
        opening: String
    ) {
        val description = stripMarkupOrNull(scrape(fixture, "fixture").first().description).shouldNotBeNull()
        description shouldStartWith opening
        description shouldNotContain "Einlassbestimmungen"
        description shouldNotContain "--------"
        description shouldNotContain "Veranstalter:"
    }

    @Test
    fun `reads a blurb that opens with a heading`() {
        scrape("admiralspalast-detail-single.html", "bodo-wartke-antigone").single().description.shouldNotBeNull() shouldStartWith
            "## Antigone - das neue Theaterstück von Bodo Wartke!"
    }

    @Test
    fun `stores no description for a production page without a blurb`() {
        scrape("admiralspalast-detail-abba.html", "abba-gold-the-concert-show-emotion").map { it.description }.distinct() shouldBe listOf(null)
    }

    @Test
    fun `postpones the abandoned date but leaves its replacement scheduled`() {
        val events = scrape("admiralspalast-detail-rescheduled.html", "alexander-stevens-constantin-schreiber")
        events shouldHaveSize 2

        val abandoned = events.first { it.eventDate == LocalDate.of(2026, 9, 15) }
        abandoned.subtitle shouldBe "verschoben auf 22.11.2027"
        abandoned.status shouldBe EventStatus.POSTPONED.name

        // "verlegt vom …" marks the date the show actually plays; the shared vocabulary would read
        // any "verlegt" as RELOCATED and mark the one certain date as moved.
        val replacement = events.first { it.eventDate == LocalDate.of(2027, 11, 22) }
        replacement.subtitle shouldBe "verlegt vom 15.09.2026"
        replacement.status shouldBe EventStatus.SCHEDULED.name
    }

    @Test
    fun `maps the venue's category onto an event type`() {
        val comedy = scrape("admiralspalast-detail-single.html", "bodo-wartke-antigone", "Comedy").first()
        comedy.eventType shouldBe EventType.COMEDY.name
        // "Comedy" is the venue's own category and is never stored as a genre.
        comedy.genre shouldBe null

        val konzert = scrape("admiralspalast-detail-single.html", "bodo-wartke-antigone", "Konzert").first()
        konzert.eventType shouldBe EventType.CONCERT.name

        // A production on no filter page keeps the theatre's own default rather than falling to OTHER.
        val untyped = scrape("admiralspalast-detail-single.html", "bodo-wartke-antigone").first()
        untyped.eventType shouldBe EventType.SHOW.name
        untyped.genre shouldBe null
    }

    @Test
    fun `reads a production that plays a single night`() {
        val events = scrape("admiralspalast-detail-single.html", "bodo-wartke-antigone")
        events shouldHaveSize 1
        events.first().eventDate.year shouldBe 2026
    }

    @Test
    fun `flags a performance whose ticket cell says AUSVERKAUFT`() {
        val events = scrape("admiralspalast-detail-sold-out.html", "olafur-arnalds-falling-apart-together")

        // The venue drops the Tickets link and prints "AUSVERKAUFT" in its place, so a missing link
        // is the only signal — without reading the cell the night looks merely unticketed.
        val soldOut = events.filter { it.soldOut }
        soldOut.shouldNotBeEmpty()
        soldOut.all { it.ticketUrl == null } shouldBe true
        events.filterNot { it.soldOut }.all { it.ticketUrl != null } shouldBe true
    }

    @Test
    fun `returns nothing for a page without a schedule`() {
        val url = "https://www.admiralspalast.theater/veranstaltung/none.html"
        scraper.scrape(Jsoup.parse("<html><body></body></html>", url), url, null).shouldBeEmpty()
    }

    @ParameterizedTest(name = "{0} ({1})")
    @MethodSource("billedTitles")
    fun `bills the act a production title names, and none for a show title`(
        title: String,
        category: String,
        expected: List<String>
    ) {
        billedNames(title, category) shouldBe expected
    }

    @ParameterizedTest(name = "{0} ({1})")
    @MethodSource("stagedFormats")
    fun `types a musical or biopical as a show without an act, whatever its category (#7818)`(
        title: String,
        category: String
    ) {
        val event = scrapeTitle(title, category)
        event.eventType shouldBe EventType.SHOW.name
        event.artists.shouldBeEmpty()
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(
        strings = [
            "This is THE GREATEST SHOW! - Die größten Musical Hits aller Zeiten - Tour 2027",
            "Jane Doe - A Musical Journey",
            "Musical Dreams on Ice"
        ]
    )
    fun `leaves the category of a title that names no musical as its format`(title: String) {
        scrapeTitle(title, "Konzert").eventType shouldBe EventType.CONCERT.name
    }

    @Test
    fun `bills a guest the title names after a support label as support`() {
        val event = scrapeTitle("Chelsea Wolfe + Support: A.A. Williams - THE DARK World Tour", "Konzert")
        event.artists.map { it.name to it.role } shouldBe listOf("Chelsea Wolfe" to ArtistRole.HEADLINER, "A.A. Williams" to ArtistRole.SUPPORT)
    }

    @Test
    fun `bills the act after with as the headliner's guest (events 17268, 17269)`() {
        val event = scrapeTitle("Nick Cave with Colin Greenwood – UK and Europe 2027", "Konzert")
        event.artists.map { it.name to it.role } shouldBe
            listOf("Nick Cave" to ArtistRole.HEADLINER, "Colin Greenwood" to ArtistRole.GUEST)
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = ["Jane Doe with the Night Band - Tour 2027", "Jane Doe with Babelsberg Film Orchestra - Tour 2027", "Jane Doe with Friends"])
    fun `keeps a with that names no act on the headliner`(title: String) {
        val event = scrapeTitle(title, "Konzert")
        event.artists.none { it.role == ArtistRole.GUEST } shouldBe true
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("promoterCredits")
    fun `keeps the company name of a promoter credit (#7592)`(
        credit: String,
        expected: String
    ) {
        scrapeTitle("Dirk Michaelis - Weihnachtstournee 2026", "Konzert", promoter = credit).promoters shouldBe listOf(expected)
    }

    /** One performance row with [title] as its `<h2>`, in the markup the production page uses, and [promoter] as its credit. */
    private fun scrapeTitle(
        title: String,
        category: String,
        promoter: String? = null
    ): ScrapedEvent {
        val url = "https://www.admiralspalast.theater/veranstaltung/fixture.html"
        val html =
            """
            <div id="eventlist"><div class="item first even">
            <div class="field date-time"><span class="value eventdate evDay">27</span>
            <span class="value eventdate evMJ">Okt 2026</span><span class="value eventdate evWdT">Di, 20:00</span></div>
            <div class="field city-venue"><span class="value eventname"><h2>$title</h2></span></div>
            </div></div>
            ${promoter?.let { """<div class="field promap"><div class="value"><div class="text">Veranstalter: $it</div></div></div>""" }.orEmpty()}
            """.trimIndent()
        return scraper.scrape(Jsoup.parse(html, url), url, category).single()
    }

    private fun billedNames(
        title: String,
        category: String
    ): List<String> = scrapeTitle(title, category).artists.map { it.name }

    private companion object {
        val SPACING = Regex("""\s+""")
        val BLURB_FIXTURES =
            listOf(
                "admiralspalast-detail-abba.html",
                "admiralspalast-detail-matinee.html",
                "admiralspalast-detail-rescheduled.html",
                "admiralspalast-detail-single.html",
                "admiralspalast-detail-sold-out.html"
            )

        /** Production pages whose admission notice sits above the blurb, and how the blurb opens. */
        @JvmStatic
        fun pagesWithAnAdmissionNotice(): List<Arguments> =
            listOf(
                Arguments.of("admiralspalast-detail-matinee.html", "Die Magie von MAMMA MIA! Live!"),
                Arguments.of("admiralspalast-detail-sold-out.html", "Der preisgekrönte Künstler")
            )

        /** Titles with a staged format after the dash, and the category the house files or could file them under. */
        @JvmStatic
        fun stagedFormats(): List<Arguments> =
            listOf(
                Arguments.of("Rocket Man - Das Elton John Biopical", "Konzert"),
                Arguments.of("Rocket Man - Das Elton John Biopical", "Show"),
                Arguments.of("HELLO! AGAIN? - Das Musical mit den Songs von Howard Carpendale", "Konzert"),
                Arguments.of("MAMMA MIA! - Das Original-Musical", "Musical"),
                Arguments.of("Conni - Das Musical!", "Comedy"),
                Arguments.of("Aladin – Das Musical", "Konzert")
            )

        /** A credit as the venue prints it, and the promoter stored. */
        @JvmStatic
        fun promoterCredits(): List<Arguments> =
            listOf(
                Arguments.of("Culture Nation Nordic, Musterstraße 12, 39232 Kalmar, Schweden", "Culture Nation Nordic"),
                Arguments.of("d2m berlin GmbH", "d2m berlin GmbH"),
                Arguments.of("Konzertbüro Muster GmbH, Berlin", "Konzertbüro Muster GmbH, Berlin")
            )

        /** Each production of #3150 as the venue titles it, and the acts it bills; the last rows must not change. */
        @JvmStatic
        fun billedTitles(): List<Arguments> =
            listOf(
                Arguments.of("Beyond the Horizon - The Sounds of Vangelis", "Konzert", emptyList<String>()),
                Arguments.of("The Magic of Hans Zimmer – The Concert", "Konzert", emptyList<String>()),
                Arguments.of("Let Me Entertain You - The Robbie Williams Show a night of greatest hits", "Konzert", emptyList<String>()),
                Arguments.of("Game of Thrones & House of the Dragon - Das Konzert", "Konzert", emptyList<String>()),
                Arguments.of("Vier Pianisten - Ein Konzert", "Konzert", emptyList<String>()),
                Arguments.of(
                    "Piano Man - A Tribute Concert to Billy Joel & St. Konrad Gospelchor Berlin",
                    "Konzert",
                    listOf("St. Konrad Gospelchor Berlin")
                ),
                Arguments.of("Soweto Gospel Choir - JOY! (Zulu: Injabulo)", "Konzert", listOf("Soweto Gospel Choir")),
                Arguments.of("Maschine - Lieder mit klassischen Saiten & Streichquintett", "Konzert", listOf("Maschine")),
                Arguments.of("Helmut Lotti goes Classic - 30th Anniversary Edition", "Konzert", listOf("Helmut Lotti")),
                Arguments.of("Moka Efti Orchestra & Benno Fürmann - Der Vorhang fällt", "Konzert", listOf("Moka Efti Orchestra", "Benno Fürmann")),
                Arguments.of("Karat 50+1", "Konzert", listOf("Karat")),
                Arguments.of("Alexander Eder Unplugged - Die Akustik Tour Live mit Band", "Konzert", listOf("Alexander Eder")),
                Arguments.of("Comedy Champions Slam - Kiezpoeten Berlin", "Comedy", emptyList<String>()),
                Arguments.of("Schund und Asche - mit Moritz Neumeier und Till Reiners", "Comedy", listOf("Moritz Neumeier", "Till Reiners")),
                // No structural cue; the class KDoc names both as the accepted cost.
                Arguments.of("Kosmos & Orchester", "Konzert", listOf("Kosmos & Orchester")),
                Arguments.of("Jahresausklang - Wo die Lerche singt", "Konzert", listOf("Jahresausklang")),
                Arguments.of("Ólafur Arnalds - Falling Apart Together", "Konzert", listOf("Ólafur Arnalds")),
                Arguments.of("Tom Gaebel & His Orchestra - A Swinging Christmas 2026", "Konzert", listOf("Tom Gaebel & His Orchestra")),
                Arguments.of("Dirk Michaelis - Weihnachtstournee 2026", "Konzert", listOf("Dirk Michaelis")),
                Arguments.of("Fischer-Z - 50th Anniversary Tour", "Konzert", listOf("Fischer-Z")),
                // A bare `A Tribute to <X>` tail is the tribute act's own billing (#2882).
                Arguments.of("THREE SIDES – A Tribute to Genesis", "Konzert", listOf("THREE SIDES")),
                // The shared `Celebrating <X> –` frame bills the acts after the dash.
                Arguments.of(
                    "Celebrating Meat Loaf' - The Neverland Express with Andrew Polec",
                    "Konzert",
                    listOf("The Neverland Express with Andrew Polec")
                ),
                Arguments.of("Lacrimosa mit Orchester - Einzige und Exklusive Orchester-Show in Europa!", "Konzert", listOf("Lacrimosa")),
                Arguments.of("Top Gun: Maverick – in Concert", "Konzert", emptyList<String>()),
                // Event 13320: the part before the first dash is a film; the ensemble follows `mit der`.
                Arguments.of(
                    "Deutschland von oben - Vivaldi: Die Vier Jahreszeiten - Live Konzert mit der Philharmonie Leipzig",
                    "Konzert",
                    listOf("Philharmonie Leipzig")
                ),
                Arguments.of("Bodo Wartke - Antigone", "Comedy", listOf("Bodo Wartke")),
                // A ballet bills the company after its work, or nobody.
                Arguments.of(
                    "Der Nussknacker - Imperial Ballet & Live Orchestra - Musik: Peter I. Tschaikowsky",
                    "Tanz/Ballett",
                    listOf("Imperial Ballet")
                ),
                Arguments.of("Nussknacker - International Festival Ballet & Orchestra", "Tanz/Ballett", listOf("International Festival Ballet")),
                Arguments.of("Der Nussknacker - Ballett mit Orchester", "Tanz/Ballett", emptyList<String>()),
                Arguments.of("Die Vier Jahreszeiten - Ballett", "Tanz/Ballett", emptyList<String>()),
                Arguments.of("Crown Ballet - Schwanensee mit Orchester", "Tanz/Ballett", listOf("Crown Ballet")),
                // #7592: the title opens with the work, and the act follows `Performed by`.
                Arguments.of("The Wall and The Dark Side of the Moon – Performed by Friends of Floyd", "Konzert", listOf("Friends of Floyd")),
                Arguments.of("The Wall and The Dark Side of the Moon – Performed by Friends of Floyd", "Show", listOf("Friends of Floyd"))
            )
    }

    @Test
    fun `bills the reader a title names before liest (event 15250)`() {
        val document = fixtureDocument("admiralspalast/admiralspalast-detail-single.html", "https://www.admiralspalast.theater/veranstaltung/ben-becker.html")
        document.select("#eventlist .item .value.eventname").forEach { it.text("Ben Becker liest: Eine Weihnachtsgeschichte von Charles Dickens") }
        document.select(".field.description .value .text").forEach { it.html("<p>Ben Becker bringt den Klassiker als szenische Lesung auf die Bühne.</p>") }

        val event = scraper.scrape(document, "https://www.admiralspalast.theater/veranstaltung/ben-becker.html", "Lesung").first()

        event.title shouldBe "Ben Becker liest: Eine Weihnachtsgeschichte von Charles Dickens"
        event.artists.map { it.name } shouldBe listOf("Ben Becker")
    }

    // The venue bolds the show where the prose names it, and the house's own headings (#6023).
    @Test
    fun `keeps the bold of the blurb`() {
        scrape("admiralspalast-detail-matinee.html", "mamma-mia").first().description.shouldNotBeNull() shouldContain "**MAMMA MIA!**"
        scrape("admiralspalast-detail-sold-out.html", "fixture").first().description.shouldNotBeNull() shouldContain "**ÜBER ÓLAFUR ARNALDS**"
    }

    // The editor ends each bold line inside the bold, `<strong>…Live!<br></strong>` (#6065).
    @Test
    fun `keeps a bold line that ends in a break`() {
        scrape("admiralspalast-detail-matinee.html", "mamma-mia").first().description.shouldNotBeNull() shouldStartWith
            "**Die Magie von MAMMA MIA! Live!**\n**Die Originalversion 2027 in Deutschland und** **Österreich auf Tour**\n" +
            "**Der größte Musicalspaß aller Zeiten**\n\n"
    }

    // The act reading takes the plain copy, so every fixture reads the words it read before #6023. A `<br>` inside a
    // paragraph is a line break now, where it was a space, so the comparison ignores how the words are spaced.
    @Test
    fun `strips the markup to the plain blurb stored before`() {
        BLURB_FIXTURES.forEach { fixture ->
            val document = fixtureDocument("admiralspalast/$fixture", "https://www.admiralspalast.theater/veranstaltung/x.html")
            val before = document.select(".field.description .value .text > *").paragraphText()
            stripMarkupOrNull(scraper.prose(document))?.replace(SPACING, " ") shouldBe before?.replace(SPACING, " ")
        }
    }
}
