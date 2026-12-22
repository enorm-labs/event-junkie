package de.norm.events.scraper.gretchen

import de.norm.events.event.ArtistRole
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.fixtureText
import de.norm.events.scraper.splitBackToBack
import de.norm.events.scraper.withWeekdayWarnings
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import org.jsoup.Jsoup
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalTime

/**
 * Uses a saved snapshot of the real Gretchen homepage as a regression fixture.
 * Gretchen renders full four-digit-year dates, so no clock injection is needed.
 */
class GretchenOverviewPageScraperTest {
    private val baseUrl = "https://www.gretchen-club.de/"
    private val scraper = GretchenOverviewPageScraper()
    private lateinit var html: String

    @BeforeEach
    fun setUp() {
        html = fixtureText("gretchen/gretchen-overview.html")
    }

    private fun scrape(): List<ScrapedEvent> = scraper.scrape(Jsoup.parse(html, baseUrl), baseUrl)

    private fun eventWithId(id: String) = scrape().first { it.sourceId == "gretchen:$id" }

    @Test
    fun `scrape extracts every gig block from the fixture`() {
        scrape() shouldHaveSize 92
    }

    @Nested
    inner class ConcertParsing {
        @Test
        fun `parses a fully populated concert`() {
            val event = eventWithId("3492")

            event.title shouldBe "TULIPA RUIZ"
            event.genre shouldBe "MPB, Pop, Electronica"
            event.eventDate shouldBe LocalDate.of(2026, 7, 10)
            event.doorsTime shouldBe LocalTime.of(19, 30)
            event.startTime shouldBe LocalTime.of(20, 30)
            event.sourceUrl shouldBe "https://www.gretchen-club.de/detail.php?id=3492"
            event.ticketUrl shouldBe "https://ra.co/events/2429097"
            event.status shouldBe "SCHEDULED"
            event.free shouldBe false
        }

        @Test
        fun `extracts the lineup performer as headliner`() {
            eventWithId("3492").artists shouldContainExactly listOf(ScrapedArtist("Tulipa Ruiz", ArtistRole.HEADLINER))
        }

        @Test
        fun `parses tiered presale and box-office prices`() {
            val event = eventWithId("3492")

            event.pricePresale shouldBe BigDecimal("12")
            event.priceBoxOffice shouldBe BigDecimal("30")
            event.priceNote shouldContain "Vorverkauf 12"
            event.priceNote shouldContain "Abendkasse 30"
        }

        @Test
        fun `resolves and percent-encodes the poster image URL`() {
            val imageUrl = eventWithId("3492").imageUrl!!

            imageUrl shouldContain "https://www.gretchen-club.de/bilder_upload/69ef32032c99b"
            imageUrl shouldContain "%20" // filename contains spaces
        }

        @Test
        fun `drops the venue itself as a promoter`() {
            // "Veranstalter*in: Gretchen" is the venue organising its own night, not an external promoter.
            eventWithId("3492").promoters.shouldBeEmpty()
        }
    }

    @Nested
    inner class ClubNightParsing {
        @Test
        fun `parses a multi-stage lineup in billing order`() {
            val event = eventWithId("3536")

            // Party-style title is kept verbatim; performers come from the .lineup stages, deduplicated.
            event.title shouldBe "saHHara x UNDERGA33 present: DAZE"
            event.artists shouldContainExactly
                listOf(
                    ScrapedArtist("Gnawa Vibes", ArtistRole.HEADLINER),
                    ScrapedArtist("HearThug", ArtistRole.SUPPORT),
                    ScrapedArtist("saHHar", ArtistRole.SUPPORT),
                    ScrapedArtist("Rabibti áTable", ArtistRole.SUPPORT),
                    ScrapedArtist("Aalia", ArtistRole.SUPPORT),
                    ScrapedArtist("DINA", ArtistRole.SUPPORT),
                    ScrapedArtist("Mefteh", ArtistRole.SUPPORT)
                )
        }

        @Test
        fun `splits a credit that names two promoters`() {
            html = html.replace("<u>saHHara</u>", "<u>Afro Haus &amp; Purple Events</u>")
            eventWithId("3536").promoters shouldContainExactly listOf("Afro Haus", "Purple Events")
        }

        @Test
        fun `keeps an external promoter and omits a missing show time`() {
            val event = eventWithId("3536")

            event.promoters shouldContainExactly listOf("saHHara")
            event.doorsTime shouldBe LocalTime.of(23, 59)
            event.startTime.shouldBeNull()
        }

        @Test
        fun `leaves box-office price null when the source says tba`() {
            val event = eventWithId("3536")

            event.pricePresale shouldBe BigDecimal("10")
            event.priceBoxOffice.shouldBeNull()
        }

        @Test
        fun `stores the cheaper early-entry tier of a time-banded door`() {
            val event = eventWithId("3541")

            event.priceBoxOffice shouldBe BigDecimal("15")
            event.priceNote shouldBe "Abendkasse 18 € (bis 23 Uhr 15 €)"
        }

        @Test
        fun `reads a presale figure that prints no euro sign before the fee words`() {
            val event = gigWithPriceLine("*Vorverkauf 29,30 inkl. Gebühren * Abendkasse tba.*")

            event.pricePresale shouldBe BigDecimal("29.30")
            event.priceBoxOffice.shouldBeNull()
            event.priceNote shouldBe "Vorverkauf 29,30 inkl. Gebühren * Abendkasse tba."
        }

        @Test
        fun `reads a whole presale figure without a euro sign`() {
            gigWithPriceLine("*Vorverkauf 24 zzgl. Gebühren * Abendkasse tba.*").pricePresale shouldBe BigDecimal("24")
        }

        @Test
        fun `keeps the euro-signed presale when the note also has the fee words`() {
            gigWithPriceLine("*Vorverkauf 29,45 € inkl. Gebühren * Abendkasse 35 €*").pricePresale shouldBe BigDecimal("29.45")
        }

        @Test
        fun `reads no price from a presale start date`() {
            val event = gigWithPriceLine("VVK ab 30.10.")

            event.pricePresale.shouldBeNull()
            event.priceBoxOffice.shouldBeNull()
        }

        private fun gigWithPriceLine(priceLine: String): ScrapedEvent {
            val html =
                """
                <div class="gig">
                    <div class="gig_top">
                        <span class="date">Sa. <strong>07.11.2026</strong><br> Doors: 19.00 <br/>Show: 20.00</span>
                    </div>
                    <div class="gig_main"><div class="scroll nano"><div class="text nano-content">
                        <span class="title">Rock<h2><a href="detail.php?id=9101">Some Band</a></h2></span>
                        <span class="box"></span><span class="lineup"><p>Some Band<br/><em>$priceLine</em></p></span>
                    </div></div></div>
                </div>
                """.trimIndent()
            return scraper.scrape(Jsoup.parse(html, baseUrl), baseUrl).single()
        }
    }

    @Nested
    inner class LineupCleaning {
        @Test
        fun `drops the set-type headings and bills the acts under DJ headings as DJs`() {
            // The shape of detail.php?id=3690 (#7150): `LIVE` over five acts, `DJ‘s` with a typographic quote over four,
            // each name followed by a no-break space. The names are invented.
            val nbsp = "\u00a0"
            val live = listOf("act.one", "act_two", "actthree__", "act4four", "act.five")
            val djs = listOf("vinyl.one.berlin", "spinnertwo", "deck.three.x", "9four9")
            val lineup =
                "LIVE<br />" + live.joinToString("") { "$it$nbsp<br />" } + "<br />" +
                    "DJ‘s<br />" + djs.joinToString("") { "$it$nbsp<br />" } + "<br /><em>*Abendkasse 10 €*</em>"

            gigWithLineup("""<span class="lineup">$lineup</span>""").artists shouldContainExactly
                listOf(ScrapedArtist(live.first(), ArtistRole.HEADLINER)) +
                live.drop(1).map { ScrapedArtist(it, ArtistRole.SUPPORT) } +
                djs.map { ScrapedArtist(it, ArtistRole.DJ) }
        }

        @Test
        fun `ends a DJ heading at its own lineup block`() {
            val lineups =
                """<span class="lineup">DJ’s<br />Anna Ray<br />Dj's<br />Bo Lind</span>""" +
                    """<span class="box"></span><span class="lineup">Some Band<br />live<br />Other Band</span>"""

            gigWithLineup(lineups).artists shouldContainExactly
                listOf(
                    ScrapedArtist("Anna Ray", ArtistRole.DJ),
                    ScrapedArtist("Bo Lind", ArtistRole.DJ),
                    ScrapedArtist("Some Band", ArtistRole.HEADLINER),
                    ScrapedArtist("Other Band", ArtistRole.SUPPORT)
                )
        }

        private fun gigWithLineup(lineupHtml: String): ScrapedEvent {
            val html =
                """
                <div class="gig">
                    <div class="gig_top">
                        <span class="date">Fr. <strong>08.01.2027</strong><br> Doors: 21.00 </span>
                    </div>
                    <div class="gig_main"><div class="scroll nano"><div class="text nano-content">
                        <span class="title"><h2><a href="detail.php?id=9102">SOME PARTY</a></h2></span>
                        <span class="box"></span>$lineupHtml
                    </div></div></div>
                </div>
                """.trimIndent()
            return scraper.scrape(Jsoup.parse(html, baseUrl), baseUrl).single()
        }

        @Test
        fun `strips bold floor headers instead of fusing them into the first act`() {
            // BOX1 "<b>AFRO FLOOR</b>MaVert", BOX2 "<b>LATIN FLOOR</b>DJ Ebbsolute"; "+ special guests" dropped.
            eventWithId("3537").artists shouldContainExactly
                listOf(
                    ScrapedArtist("MaVert", ArtistRole.HEADLINER),
                    ScrapedArtist("Tommy Tea", ArtistRole.SUPPORT),
                    ScrapedArtist("DJ Ebbsolute", ArtistRole.SUPPORT),
                    ScrapedArtist("Juliany LSP", ArtistRole.SUPPORT),
                    ScrapedArtist("Juan Virviescas", ArtistRole.SUPPORT)
                )
        }

        @Test
        fun `drops host and visuals credits and member lists, keeps the opening DJ`() {
            // Trailing lineup mixes "Hosted by …", a "(Bass)/(Keys)/(Drums)" member list, and "Opening DJ-Set by …".
            eventWithId("3531").artists.flatMap { splitBackToBack(it) } shouldContainExactly
                listOf(
                    ScrapedArtist("Peter Somuah", ArtistRole.HEADLINER),
                    ScrapedArtist("Skyline Sun", ArtistRole.SUPPORT),
                    ScrapedArtist("Outta Line", ArtistRole.SUPPORT),
                    ScrapedArtist("Allynx", ArtistRole.SUPPORT),
                    // Billed `Allynx b2b Sean Steinfeger` (#5745).
                    ScrapedArtist("Sean Steinfeger", ArtistRole.SUPPORT, b2bWithPrevious = true)
                )
        }

        @Test
        fun `strips a support prefix and drops the rescheduled-date note`() {
            // Trailing lineup: "Support: Steinza" + "Ersatztermin vom 11.02.2026".
            eventWithId("3450").artists shouldContainExactly
                listOf(
                    ScrapedArtist("Matt Maeson", ArtistRole.HEADLINER),
                    ScrapedArtist("Steinza", ArtistRole.SUPPORT)
                )
        }

        @Test
        fun `does not mint credit lines, floor headers or notes as artists`() {
            val allArtists = scrape().flatMap { it.artists }.map { it.name }
            allArtists.forEach { name ->
                name shouldNotContain "FLOOR"
                name shouldNotContain "Ersatztermin"
                name shouldNotContain "Hosted by"
                name shouldNotContain "Live Visuals"
                name shouldNotContain "Opening DJ-Set"
                name shouldNotContain "verlegt"
            }
        }

        // The venue writes its relocation note two ways. The sentence form ("Die Show wird aus dem
        // Gretchen in das Metropol verlegt.") is long enough for the ten-word prose guard, but the
        // terse form is only three words and was billed as a support act — a live import stored
        // "verlegt vom Frannz" as an artist of the relocated Mad Tsai show.
        @Test
        fun `drops a terse relocation note that is too short for the prose guard`() {
            val html =
                """
                <div class="gig">
                    <div class="gig_top">
                        <span class="date">Sa. <strong>26.09.2026</strong><br> Doors: 19.30 <br/>Show: 20.30</span>
                    </div>
                    <div class="gig_main"><div class="scroll nano"><div class="text nano-content">
                        <span class="title">Rap<h2><a href="detail.php?id=9001">Trinity presents: MAD TSAI - The Bite Back Tour</a></h2></span>
                        <span class="box"></span><span class="lineup"><p>Mad Tsai<br/></p></span>
                        <span class="box"></span><span class="lineup">verlegt vom Frannz</span>
                    </div></div></div>
                </div>
                """.trimIndent()

            val event = scraper.scrape(Jsoup.parse(html, baseUrl), baseUrl).single()

            event.artists shouldContainExactly listOf(ScrapedArtist("Mad Tsai", ArtistRole.HEADLINER))
        }

        // Event 1703: a band billed under `Support:` whose name ends in `Special` is no night name (#5703).
        @Test
        fun `bills a support act whose name ends in Special and no sold-out note`() {
            val html =
                """
                <div class="gig">
                    <div class="gig_top">
                        <span class="date">So. <strong>29.11.2026</strong><br> Doors: 19.00 <br/>Show: 20.00</span>
                    </div>
                    <div class="gig_main"><div class="scroll nano"><div class="text nano-content">
                        <span class="title">Rap<h2><a href="detail.php?id=3547">Trinity presents: Tiffany Day</a></h2></span>
                        <span class="box"></span><span class="lineup">Tiffany Day (BROKE/US) *live*</span>
                        <span class="box"></span><span class="lineup">Support: &nbsp;Somewhere Special (US)<br /><br />Ausverkauft - keine Abendkasse</span>
                    </div></div></div>
                </div>
                """.trimIndent()

            val event = scraper.scrape(Jsoup.parse(html, baseUrl), baseUrl).single()

            event.artists shouldContainExactly
                listOf(ScrapedArtist("Tiffany Day", ArtistRole.HEADLINER), ScrapedArtist("Somewhere Special", ArtistRole.SUPPORT))
        }

        @Test
        fun `strips a bare trailing DJ-Set suffix off a performer name`() {
            // "Acid Arab DJ-Set" / "Paty Vapor DJ-Set" are the acts "Acid Arab" / "Paty Vapor".
            eventWithId("3550").artists.first() shouldBe ScrapedArtist("Acid Arab", ArtistRole.HEADLINER)
            eventWithId("3560").artists shouldContainExactly
                listOf(
                    ScrapedArtist("System Olympia", ArtistRole.HEADLINER),
                    ScrapedArtist("Paty Vapor", ArtistRole.SUPPORT)
                )
        }

        @Test
        fun `splits an inline feat credit into separate acts, the guest on its act's row`() {
            // "Mop Mop ft. Anthony Joseph" → the main act plus its featured guest, who shares its row (#6131).
            eventWithId("3518").artists shouldContainExactly
                listOf(
                    ScrapedArtist("Mop Mop", ArtistRole.HEADLINER),
                    ScrapedArtist("Anthony Joseph", ArtistRole.SUPPORT, featuredWithPrevious = true),
                    ScrapedArtist("Phat Fred", ArtistRole.SUPPORT)
                )
            // A feat credit on a mid-lineup line splits too ("The Bug ft. Dis Fig"), and the
            // "w/" collaboration shorthand splits as well ("Tikiman w/Scion" → "Tikiman" + "Scion").
            eventWithId("3519").artists.map { it.name to it.featuredWithPrevious } shouldContainExactly
                listOf(
                    "Tikiman" to false,
                    "Scion" to true,
                    "JK Flesh" to false,
                    "The Bug" to false,
                    "Dis Fig" to true,
                    "Ghost Dubs" to false,
                    "Gorgonn" to false
                )
        }

        @Test
        fun `recovers the headliner from a presents-title when the lineup is empty`() {
            // "Landstreicher presents: XAVI - Sorgenfrei Tour 2027" has a price-only lineup, so
            // the act is taken from the title: the "<promoter> presents:" prefix and the tour
            // tail are stripped down to "XAVI".
            eventWithId("3496").artists shouldContainExactly listOf(ScrapedArtist("XAVI", ArtistRole.HEADLINER))
        }

        @Test
        fun `does not mint a compound event label as the fallback headliner`() {
            // "MIND Enterprises GmbH presents: WRESTLEFEST Europa - Opening Night" also has an
            // empty lineup, but the title remainder keeps a spaced dash (a compound event label,
            // not a clean act), so no artist is recovered.
            eventWithId("3546").artists.shouldBeEmpty()
        }

        @Test
        fun `drops a trailing plus-tag stylisation`() {
            // "Okvsho +experience" is the act "Okvsho"; "+experience" is a stylisation, not a second act.
            eventWithId("3453").artists shouldContainExactly
                listOf(
                    ScrapedArtist("Okvsho", ArtistRole.HEADLINER),
                    ScrapedArtist("Sean Steinfeger", ArtistRole.SUPPORT)
                )
        }

        // detail.php?id=3543 and id=3571: the second `.lineup` block adds acts after the main
        // billing with a leading "+", and its <em> price note holds the only <br> between two lines.
        @Test
        fun `keeps a line break that sits inside an em and strips a leading plus`() {
            val html =
                """
                <div class="gig">
                    <div class="gig_top">
                        <span class="date">Do. <strong>05.11.2026</strong><br> Doors: 20.00</span>
                    </div>
                    <div class="gig_main"><div class="scroll nano"><div class="text nano-content">
                        <span class="title">Afro<h2><a href="detail.php?id=3543">Àbáse</a></h2></span>
                        <span class="box"></span><span class="lineup"><p>Àbáse  (Analogue Foundation & Oshu Records/HU/D ) *live*<br />ZENA    (Brownswood Rec./UK) *live*<br /></p></span>
                        <span class="box"></span><span class="lineup">+ guests<em><br /><br /></em>Opening DJ-Set by Sean Steinfeger<em><br /><br />*Vorverkauf 12 €/ 18 €/ 24 € zzgl. Gebühren * Abendkasse tba.*</em></span>
                        <span class="box"></span><span class="lineup">+ Mittelmeer Monologe</span>
                    </div></div></div>
                </div>
                """.trimIndent()

            val event = scraper.scrape(Jsoup.parse(html, baseUrl), baseUrl).single()

            event.artists.map { it.name } shouldContainExactly
                listOf("Àbáse", "ZENA", "Sean Steinfeger", "Mittelmeer Monologe")
        }

        // detail.php?id=3575: production stored `Sean Steinfeger & Phonomat` as one act; Gretchen bills each DJ alone elsewhere (#3579).
        @Test
        fun `splits two DJs on an opening-set line and keeps a friends tail whole`() {
            fun openingLine(line: String) =
                """
                <div class="gig">
                    <div class="gig_top">
                        <span class="date">So. <strong>18.10.2026</strong><br> Doors: 19.00<br> Show: 20.00</span>
                    </div>
                    <div class="gig_main"><div class="scroll nano"><div class="text nano-content">
                        <span class="title">Jazz<h2><a href="detail.php?id=3575">Headliner</a></h2></span>
                        <span class="box"></span><span class="lineup"><p>Headliner (UK) *live*<br /></p></span>
                        <span class="box"></span><span class="lineup">$line<em><br /><br />*Vorverkauf 12 € zzgl. Gebühren * Abendkasse 15 €*</em></span>
                    </div></div></div>
                </div>
                """.trimIndent()

            fun artistsOf(line: String) = scraper.scrape(Jsoup.parse(openingLine(line), baseUrl), baseUrl).single().artists

            artistsOf("Opening DJ-Set by Sean Steinfeger &amp; Phonomat") shouldContainExactly
                listOf(
                    ScrapedArtist("Headliner", ArtistRole.HEADLINER),
                    ScrapedArtist("Sean Steinfeger", ArtistRole.SUPPORT),
                    ScrapedArtist("Phonomat", ArtistRole.SUPPORT)
                )
            artistsOf("Opening DJ-Set by Feo &amp; Friends").map { it.name } shouldContainExactly listOf("Headliner", "Feo & Friends")
            artistsOf("Opening DJ-Set by Allynx b2b Sean Steinfeger").map { it.name } shouldContainExactly
                listOf("Headliner", "Allynx b2b Sean Steinfeger")
        }

        // detail.php?id=3552: production stored `Lxst Cxntury & Æstral` as one support act; both tour separately (#3747).
        @Test
        fun `splits two acts on a support line and keeps an annotation or a friends tail whole`() {
            fun supportLine(line: String) =
                """
                <div class="gig">
                    <div class="gig_top">
                        <span class="date">Fr. <strong>23.10.2026</strong><br> Doors: 19.30<br> Show: 20.30</span>
                    </div>
                    <div class="gig_main"><div class="scroll nano"><div class="text nano-content">
                        <span class="title">Phonk<h2><a href="detail.php?id=3552">Trinity presents: SKELER - Nightfall World Tour</a></h2></span>
                        <span class="box"></span><span class="lineup"><p>SKELER (UK) *live*<br />$line<br /></p></span>
                        <span class="box"></span><span class="lineup"><em>*Vorverkauf 25 € zzgl. Gebühren * Abendkasse 30 €*</em></span>
                    </div></div></div>
                </div>
                """.trimIndent()

            fun namesOf(line: String) =
                scraper
                    .scrape(Jsoup.parse(supportLine(line), baseUrl), baseUrl)
                    .single()
                    .artists
                    .map { it.name }

            scraper.scrape(Jsoup.parse(supportLine("Support: LXST CXNTURY &amp; ÆSTRAL"), baseUrl), baseUrl).single().artists shouldContainExactly
                listOf(
                    ScrapedArtist("SKELER", ArtistRole.HEADLINER),
                    ScrapedArtist("LXST CXNTURY", ArtistRole.SUPPORT),
                    ScrapedArtist("ÆSTRAL", ArtistRole.SUPPORT)
                )
            namesOf("Support: Carly Cosgrove (US) *live* &amp; GiGi Girls (Papercup Rec./D/IT)") shouldContainExactly
                listOf("SKELER", "Carly Cosgrove", "GiGi Girls")
            namesOf("Support: GiGi Girls (Papercup Rec./D/IT)") shouldContainExactly listOf("SKELER", "GiGi Girls")
            namesOf("Support: Feo &amp; Friends") shouldContainExactly listOf("SKELER", "Feo & Friends")
        }

        // Production stored `Allynx b2b Sean Steinfeger` and `Slimzee b2b Grandmixxer` as one act each (#1844).
        @Test
        fun `a back-to-back slot splits into two acts at the import boundary`() {
            val html =
                """
                <div class="gig">
                    <div class="gig_top">
                        <span class="date">Sa. <strong>21.11.2026</strong><br> Doors: 23.00</span>
                    </div>
                    <div class="gig_main"><div class="scroll nano"><div class="text nano-content">
                        <span class="title">Dub<h2><a href="detail.php?id=3600">The Bug presents: Pressure</a></h2></span>
                        <span class="box"></span><span class="lineup"><p>The Bug<br />Slimzee b2b Grandmixxer<br /></p></span>
                    </div></div></div>
                </div>
                """.trimIndent()

            val event = scraper.scrape(Jsoup.parse(html, baseUrl), baseUrl).single()

            event.artists.flatMap { splitBackToBack(it.name) } shouldContainExactly listOf("The Bug", "Slimzee", "Grandmixxer")
        }

        // detail.php?id=3587: production stored `alllone b2b Karakara` as one act and `+ more` as an act called "more" (#2966).
        // The scraper strips the label bracket; the import boundary splits the slot.
        @Test
        fun `a back-to-back slot behind a label bracket splits at the boundary, and a more-to-come line is dropped`() {
            val html =
                """
                <div class="gig">
                    <div class="gig_top">
                        <span class="date">Sa. <strong>14.11.2026</strong><br> Doors: 23.00</span>
                    </div>
                    <div class="gig_main"><div class="scroll nano"><div class="text nano-content">
                        <span class="title">Drum &amp; Bass<h2><a href="detail.php?id=3587">Impulse Basskultur</a></h2></span>
                        <span class="box"></span><span class="lineup"><p><b>Impulse Basskultur</b>Pulp Kitchen   (Greynote/AT)<br />alllone  b2b Karakara (GreyNote, Impulse Basskultur, hng.picnics /D)<br />Slimzee  b2b Grandmixxer (Tower Block, Rinse, SLSA/UK)<br />Double Penetration (FLOWWW b2b Joe Cleen)<br /></p></span>
                        <span class="box"></span><span class="lineup">+ more<br /><br /><em>*Vorverkauf 12 €/ 15 €/ 18 € zzgl. Gebühren * Abendkasse 20 €*</em></span>
                    </div></div></div>
                </div>
                """.trimIndent()

            val event = scraper.scrape(Jsoup.parse(html, baseUrl), baseUrl).single()

            event.artists.flatMap { splitBackToBack(it.name) } shouldContainExactly
                listOf("Pulp Kitchen", "alllone", "Karakara", "Slimzee", "Grandmixxer", "Double Penetration")
        }

        // Production stored `Marthe X Pilani Bubu` as one act; `NOAH X PETTER` is the duo's own credit (#2365).
        @Test
        fun `splits an x co-bill and keeps a duo that releases under the join`() {
            val html =
                """
                <div class="gig">
                    <div class="gig_top">
                        <span class="date">Mo. <strong>16.11.2026</strong><br> Doors: 20.00</span>
                    </div>
                    <div class="gig_main"><div class="scroll nano"><div class="text nano-content">
                        <span class="title">Jazz<h2><a href="detail.php?id=3592">L'Oreille en friche presents: MARTHE X PILANI BUBU</a></h2></span>
                        <span class="box"></span><span class="lineup"><p>Marthe X Pilani Bubu (L'Oreille en Friche/FR/ZA) *live*<br />NOAH X PETTER (LEITER/D) *live*<br /></p></span>
                    </div></div></div>
                </div>
                """.trimIndent()

            val event = scraper.scrape(Jsoup.parse(html, baseUrl), baseUrl).single()

            event.artists.map { it.name } shouldContainExactly listOf("Marthe", "Pilani Bubu", "NOAH X PETTER")
        }

        // Production stored three sentences of a cancellation notice as support acts (#2167).
        @Test
        fun `reads a lineup block that holds a notice sentence as no acts`() {
            val html =
                """
                <div class="gig">
                    <div class="gig_top">
                        <span class="date">Mi. <strong>30.09.2026</strong><br> Doors: 19.30</span>
                    </div>
                    <div class="gig_main"><div class="scroll nano"><div class="text nano-content">
                        <span class="title">Afro-Jazz<h2><a href="detail.php?id=3518">MOP MOP ft. ANTHONY JOSEPH // CANCELLED</a></h2></span>
                        <span class="box"></span><span class="lineup"><p>Mop Mop ft. Anthony Joseph (Agogo/!K7/IT) *live*<br /></p></span>
                        <span class="box"></span><span class="lineup">Leider entfällt das Konzert, da aufgrund eines Streiks in Italien die Flüge gestrichen wurden.<br />Tickets können da zurückgegeben werden, wo sie gekauft wurden.<br />Wir suchen einen neuen Termin, um das Konzert nachzuholen.<br />Es tut uns sehr leid.<em><br /></em></span>
                    </div></div></div>
                </div>
                """.trimIndent()

            val event = scraper.scrape(Jsoup.parse(html, baseUrl), baseUrl).single()

            event.artists.map { it.name } shouldContainExactly listOf("Mop Mop", "Anthony Joseph")
        }

        @Test
        fun `keeps a lineup block whose act name ends in an exclamation mark`() {
            val html =
                """
                <div class="gig">
                    <div class="gig_top">
                        <span class="date">Fr. <strong>16.10.2026</strong><br> Doors: 23.00</span>
                    </div>
                    <div class="gig_main"><div class="scroll nano"><div class="text nano-content">
                        <span class="title">Drag<h2><a href="detail.php?id=3556">Queens Night</a></h2></span>
                        <span class="box"></span><span class="lineup"><p>Nena Polap <br />Trust The Girl <br /></p></span>
                        <span class="box"></span><span class="lineup"><p>Ployceebell <br />Krizzi with the K! <br /></p></span>
                    </div></div></div>
                </div>
                """.trimIndent()

            val event = scraper.scrape(Jsoup.parse(html, baseUrl), baseUrl).single()

            event.artists.map { it.name } shouldContainExactly listOf("Nena Polap", "Trust The Girl", "Ployceebell", "Krizzi", "the K!")
        }

        // Production stored `Box 2: Bassism + Impulse Basskultur` as one act (#1843).
        @Test
        fun `drops a room label and splits the crews after it`() {
            val html =
                """
                <div class="gig">
                    <div class="gig_top">
                        <span class="date">Sa. <strong>21.11.2026</strong><br> Doors: 23.00</span>
                    </div>
                    <div class="gig_main"><div class="scroll nano"><div class="text nano-content">
                        <span class="title">Drum &amp; Bass<h2><a href="detail.php?id=3601">30 Years Recycle</a></h2></span>
                        <span class="box"></span><span class="lineup"><p>Congo Natty<br />Box 2: Bassism + Impulse Basskultur<br /></p></span>
                    </div></div></div>
                </div>
                """.trimIndent()

            val event = scraper.scrape(Jsoup.parse(html, baseUrl), baseUrl).single()

            event.artists.map { it.name } shouldContainExactly listOf("Congo Natty", "Bassism", "Impulse Basskultur")
        }

        // detail.php?id=3480 (#1761): the page opens `*live` and never closes it.
        @Test
        fun `strips a star marker the page never closed`() {
            val html =
                """
                <div class="gig">
                    <div class="gig_top">
                        <span class="date">Mi. <strong>07.10.2026</strong><br> Doors: 20.00</span>
                    </div>
                    <div class="gig_main"><div class="scroll nano"><div class="text nano-content">
                        <span class="title">Brasil<h2><a href="detail.php?id=3480">Sessa</a></h2></span>
                        <span class="box"></span><span class="lineup"><p>Sessa  (Mexican Summer/BR/US) *live*<br /></p></span>
                        <span class="box"></span><span class="lineup">Support: Tontom (BR) *live<em><br /><br />*Vorverkauf 25 € zzgl. Gebühren * Abendkasse 30 €*</em></span>
                    </div></div></div>
                </div>
                """.trimIndent()

            val event = scraper.scrape(Jsoup.parse(html, baseUrl), baseUrl).single()

            event.artists.map { it.name } shouldContainExactly listOf("Sessa", "Tontom")
        }

        // detail.php?id=3651 (#6404): `DANCE PERFORMANCE: ` heads the second box and was billed as an act.
        @Test
        fun `drops a heading line that ends in a colon and bills the acts below it`() {
            val html =
                """
                <div class="gig">
                    <div class="gig_top">
                        <span class="date">So. <strong>07.03.2027</strong><br> Doors: 19.00</span>
                    </div>
                    <div class="gig_main"><div class="scroll nano"><div class="text nano-content">
                        <span class="title">HipHop, Rap<h2><a href="detail.php?id=3651">JENSEITS VON NELKEN UND PRALINEN Festival 2027</a></h2></span>
                        <span class="box"></span><span class="lineup"><p>Adriana   (INRI Records / Metatron/IT) *live*<br />Alwa  (Alwa Music, Tiluchi Records/BO) *live*<br />Aunty Rayzor  ( Nyege Nyege Tapes, Hakuna Kulala/NG) *live*<br />Magui  (SN) *live*<br /></p></span>
                        <span class="box"></span><span class="lineup">DANCE PERFORMANCE: <br /><br />Brujas Collective (D)<br />Jolgorio (ES)<br />La Caramelita (CA/US/FR)<em><br /><br />*Vorverkauf ab 21 € zzgl. Gebühren * Abendkasse tba.*</em></span>
                    </div></div></div>
                </div>
                """.trimIndent()

            val event = scraper.scrape(Jsoup.parse(html, baseUrl), baseUrl).single()

            event.artists.map { it.name } shouldContainExactly
                listOf("Adriana", "Alwa", "Aunty Rayzor", "Magui", "Brujas Collective", "Jolgorio", "La Caramelita")
        }

        @Test
        fun `reads a colon line as a heading only when nothing follows the colon`() {
            fun namesOf(lineup: String) =
                scraper
                    .scrape(
                        Jsoup.parse(
                            """
                            <div class="gig">
                                <div class="gig_top"><span class="date">Fr. <strong>05.03.2027</strong><br> Doors: 19.00</span></div>
                                <div class="gig_main"><div class="scroll nano"><div class="text nano-content">
                                    <span class="title">Pop<h2><a href="detail.php?id=9001">Test Night</a></h2></span>
                                    <span class="box"></span><span class="lineup">$lineup</span>
                                </div></div></div>
                            </div>
                            """.trimIndent(),
                            baseUrl
                        ),
                        baseUrl
                    ).single()
                    .artists
                    .map { it.name }

            assertSoftly {
                namesOf("Headliner<br />Live Acts:&nbsp;<br />Act One") shouldContainExactly listOf("Headliner", "Act One")
                namesOf("Headliner<br />DJs :  <br />Act One") shouldContainExactly listOf("Headliner", "Act One")
                namesOf("Headliner<br />Support: Act One") shouldContainExactly listOf("Headliner", "Act One")
                namesOf("Headliner<br />Wham: The Band + Act One") shouldContainExactly listOf("Headliner", "Wham: The Band", "Act One")
                namesOf("Headliner<br /><b>DANCE PERFORMANCE:</b>Act One") shouldContainExactly listOf("Headliner", "Act One")
            }
        }
    }

    @Nested
    inner class TitleCleaning {
        @Test
        fun `strips the anniversary-series banner from the title`() {
            // "15 Years GRETCHEN: RYMDEN" → the act "RYMDEN"; artists are unaffected.
            val event = eventWithId("3468")
            event.title shouldBe "RYMDEN"
            event.artists.first() shouldBe ScrapedArtist("Rymden", ArtistRole.HEADLINER)
        }

        @Test
        fun `leaves a non-Gretchen NN-Years title intact`() {
            // The strip is anchored on "Gretchen", so "Recycle: 15 Years FLEXOUT AUDIO" is kept.
            eventWithId("3532").title shouldBe "Recycle: 15 Years FLEXOUT AUDIO"
        }
    }

    @Nested
    inner class EventTypeInference {
        @Test
        fun `defaults a live-music listing to CONCERT`() {
            eventWithId("3492").eventType shouldBe "CONCERT"
        }

        @Test
        fun `types a festival title as FESTIVAL`() {
            eventWithId("3537").eventType shouldBe "FESTIVAL"
        }

        @Test
        fun `types club-night and DJ-set titles as PARTY`() {
            eventWithId("3530").eventType shouldBe "PARTY" // "… CLUB NIGHT"
            eventWithId("3511").eventType shouldBe "PARTY" // "BALKANBEATS - Robert Soko DJ-Set"
        }

        @Test
        fun `types a night with late doors and no show time as PARTY`() {
            // "saHHara x UNDERGA33 present: DAZE" prints only "Doors: 23.59" (#3157).
            eventWithId("3536").eventType shouldBe "PARTY"
        }

        @Test
        fun `keeps a concert with a show time, a festival and an early doors-only night as they are`() {
            assertSoftly {
                // "TULIPA RUIZ": "Doors: 19.30 Show: 20.30".
                eventWithId("3492").eventType shouldBe "CONCERT"
                // The Afro Latin festival prints only "Doors: 23.59" and stays a festival.
                eventWithId("3537").eventType shouldBe "FESTIVAL"
            }
        }

        @Test
        fun `types by the doors at the club-night boundary`() {
            assertSoftly {
                typeOf("Doors: 22.00") shouldBe "PARTY"
                typeOf("Doors: 21.00") shouldBe "CONCERT"
                typeOf("Doors: 22.00 <br/>Show: 23.00") shouldBe "CONCERT"
                typeOf("Doors:") shouldBe "CONCERT"
            }
        }

        private fun typeOf(times: String): String? {
            val page =
                """
                <div class="gig"><span class="date">Fr. <strong>23.10.2026</strong><br> $times</span>
                <div class="title">House<h2><a href="detail.php?id=1">GIRLS TOWN</a></h2></div></div>
                """.trimIndent()
            return scraper.scrape(Jsoup.parse(page, baseUrl), baseUrl).single().eventType
        }
    }

    @Nested
    inner class StatusParsing {
        @Test
        fun `maps a cancelled event and strips the status suffix from the title`() {
            val event = eventWithId("3528")

            event.title shouldBe "Deputamadre Club presents: 3BALLMTY"
            event.title shouldNotContain "//"
            event.status shouldBe "CANCELLED"
        }

        @Test
        fun `maps a relocated event and drops the prose relocation note from the lineup`() {
            val event = eventWithId("3420")

            event.title shouldBe "Trinity presents: MUCCO"
            event.status shouldBe "RELOCATED"
            // The .lineup carries a 10-word "verlegt" sentence that must not be minted as an artist.
            event.artists shouldContainExactly listOf(ScrapedArtist("Mucco", ArtistRole.HEADLINER))
            // The badge and the headline tail travel with the row; the boundary names the destination (#1551).
            event.statusNote shouldBe "neuer Ort  verlegt ins Metropol"
            event.toEventEntity(venueId = 1L, venueSlug = "gretchen", eventSourceId = 1L).relocatedTo shouldBe "Metropol"
        }

        @Test
        fun `a concert with no sold-out sign is not sold out`() {
            eventWithId("3492").soldOut shouldBe false
        }
    }

    @Nested
    inner class SoldOut {
        // Event 3554 from the listing on 2026-10-22: the badge, the headline tail and a lineup line all say it.
        private fun gig(
            badge: String = "<span class=\"rotated\"> Ausverkauft</span>",
            headline: String = "daoud  // SOLD OUT",
            notice: String = "Ausverkauft - keine Abendkasse"
        ) = """
            <div class="gig">
                <span class="date">Mi. <strong>04.11.2026</strong><br> Doors: 19.30 <br/>Show: 20.30</span>
                <span class="img">$badge<a href="detail.php?id=3554"><img class="img" src="./bilder_upload/daoud.jpg" alt=""></a></span>
                <div class="gig_main"><div class="scroll nano"><div class="text nano-content">
                    <span class="title">Jazz<h2><a href="detail.php?id=3554">$headline</a></h2></span>
                    <span class="box"></span>
                    <span class="lineup"><p>daoud  (ACT, Le Studio du Renard/FR) *live*<br /></p></span><span class="box">
                    </span><span class="lineup">$notice</span>
                </div></div></div>
            </div>
            """.trimIndent()

        private fun scrapeGig(html: String) = scraper.scrape(Jsoup.parse(html, baseUrl), baseUrl).single()

        @Test
        fun `bills the act alone and stores the night sold out`() {
            val event = scrapeGig(gig())

            assertSoftly {
                event.title shouldBe "daoud"
                event.artists shouldContainExactly listOf(ScrapedArtist("daoud", ArtistRole.HEADLINER))
                event.soldOut shouldBe true
                event.status shouldBe "SCHEDULED"
                event.toEventEntity(venueId = 1L, venueSlug = "gretchen", eventSourceId = 1L).soldOut shouldBe true
            }
        }

        @Test
        fun `the headline tail alone marks it sold out`() {
            scrapeGig(gig(badge = "", notice = "")).soldOut shouldBe true
        }

        @Test
        fun `the lineup line alone marks it sold out and is not billed`() {
            val event = scrapeGig(gig(badge = "", headline = "daoud"))

            event.soldOut shouldBe true
            event.artists.map { it.name } shouldContainExactly listOf("daoud")
        }

        @Test
        fun `the badge alone marks it sold out`() {
            scrapeGig(gig(headline = "daoud", notice = "")).soldOut shouldBe true
        }

        @Test
        fun `an act with the word later in its name is billed and sells nothing`() {
            val event = scrapeGig(gig(badge = "", headline = "daoud", notice = "The Sold Out Club"))

            event.soldOut shouldBe false
            event.artists.map { it.name } shouldContainExactly listOf("daoud", "The Sold Out Club")
        }

        @Test
        fun `a cancelled sold-out night is stored cancelled, not sold out`() {
            val event = scrapeGig(gig(headline = "daoud // CANCELLED"))

            event.status shouldBe "CANCELLED"
            event.toEventEntity(venueId = 1L, venueSlug = "gretchen", eventSourceId = 1L).soldOut shouldBe false
        }
    }

    @Nested
    inner class HeldElsewhere {
        // Events 3627 and 3625 from the listing on 2026-10-27 (#4042).
        private fun gig(
            headline: String = "ACID ARAB live @ HUXLEYS",
            notice: String = "<strong>Das Konzert findet im Huxleys am Hermannplatz statt.</strong>",
            promoter: String = "Gretchen @ Huxleys",
            badge: String = ""
        ) = """
            <div class="gig">
                <span class="date">Fr. <strong>02.04.2027</strong><br> Doors: 19.00 <br/>Show: 20.00</span>
                <span class="img">$badge<a href="detail.php?id=3627"><img class="img" src="./bilder_upload/acid-arab.jpg" alt=""></a></span>
                <div class="gig_main"><div class="scroll nano"><div class="text nano-content">
                    <span class="title">Electronica<h2><a href="detail.php?id=3627">$headline</a></h2></span>
                    <span class="box"></span>
                    <span class="lineup"><p>Acid Arab  (All Night Long, Crammed Discs/FR) *live*<br /></p></span><span class="box">
                    </span><span class="lineup">$notice<em><br /><br />*Vorverkauf 30 € zzgl. Gebühren * Abendkasse tba.*</em></span>
                </div></div></div>
                <p class="footer"><span class="promoter" >Veranstalter*in: $promoter</span></p>
            </div>
            """.trimIndent()

        private fun scrapeGig(html: String) = scraper.scrape(Jsoup.parse(html, baseUrl), baseUrl)

        @Test
        fun `skips a night the page holds at another venue`() {
            scrapeGig(gig()).shouldBeEmpty()
        }

        @Test
        fun `any one signal is enough to skip the night`() {
            assertSoftly {
                scrapeGig(gig(notice = "", promoter = "Gretchen")).shouldBeEmpty()
                scrapeGig(gig(headline = "ACID ARAB live", notice = "")).shouldBeEmpty()
                scrapeGig(gig(headline = "ACID ARAB live", promoter = "Gretchen")).shouldBeEmpty()
            }
        }

        @Test
        fun `keeps a night whose signals name Gretchen itself`() {
            val events =
                scrapeGig(
                    gig(
                        headline = "ACID ARAB live @ GRETCHEN",
                        notice = "Das Konzert findet im Gretchen statt.",
                        promoter = "Afro Haus @ Gretchen"
                    )
                )

            events.single().title shouldBe "ACID ARAB live @ GRETCHEN"
        }

        @Test
        fun `keeps a night moved away as RELOCATED`() {
            val event = scrapeGig(gig(badge = "<span class=\"rotated\">neuer Ort</span>")).single()

            event.status shouldBe "RELOCATED"
        }

        @Test
        fun `keeps a night with no sign of another venue`() {
            scrapeGig(gig(headline = "ACID ARAB live", notice = "", promoter = "Gretchen")).single().artists shouldContainExactly
                listOf(ScrapedArtist("Acid Arab", ArtistRole.HEADLINER))
        }
    }

    @Test
    fun `does not bill a presale-date line as an act`() {
        val html =
            """
            <div class="gig">
                <span class="date">Fr. <strong>12.03.2027</strong><br> Doors: 19.00 <br/>Show: 20.00</span>
                <div class="gig_main"><div class="scroll nano"><div class="text nano-content">
                    <span class="title">MPB, Pop<h2><a href="detail.php?id=3625">Trinity presents:  JORGE VERCILLO</a></h2></span>
                    <span class="box"></span>
                    <span class="lineup"><p>Jorge Vercillo   (EMI, Sony, ELO Produções, Torilo/BR) *live*<br /></p></span><span class="box">
                    </span><span class="lineup">VVK ab 30.10.<br />Vorverkaufsstart Freitag</span>
                </div></div></div>
            </div>
            """.trimIndent()

        scraper.scrape(Jsoup.parse(html, baseUrl), baseUrl).single().artists shouldContainExactly
            listOf(ScrapedArtist("Jorge Vercillo", ArtistRole.HEADLINER))
    }

    @Test
    fun `every scraped event has the required identity fields`() {
        scrape().forEach { event ->
            event.title.isNotBlank() shouldBe true
            event.sourceId.startsWith("gretchen:") shouldBe true
            event.sourceUrl.startsWith("https://www.gretchen-club.de/detail.php?id=") shouldBe true
        }
    }

    @Test
    fun `reads a free-entry line as the price note, so the night is free`() {
        // Event 3603 from the listing on 2026-09-30: a Tag der Clubkultur night.
        val html = fixtureText("gretchen/gretchen-overview-free-entry.html")
        val baseUrl = "https://www.gretchen-club.de/"
        val night = GretchenOverviewPageScraper().scrape(Jsoup.parse(html, baseUrl), baseUrl).single()

        night.priceNote shouldBe "freier Eintritt // Anmeldung erforderlich"
        night.pricePresale.shouldBeNull()
        night.toEventEntity(venueId = 1L, venueSlug = "gretchen", eventSourceId = 1L).free shouldBe true
    }

    @Test
    fun `moves a gig whose weekday names the neighbouring month`() {
        // 3 September 2026 is a Thursday; the Saturday the heading names is 3 October.
        val gig =
            """<div class="gig"><span class="date">Sa. <strong>03.09.2026</strong><br> Doors: 19.30</span>""" +
                """<span class="title">Rap<h2><a href="detail.php?id=9002">Show</a></h2></span></div>"""
        val (events, warnings) = withWeekdayWarnings { scraper.scrape(Jsoup.parse(gig, baseUrl), baseUrl) }

        events.single().eventDate shouldBe LocalDate.of(2026, 10, 3)
        warnings shouldHaveSize 1
    }

    @Test
    fun `splits the guests a credit after ft names`() {
        html =
            html.replace(
                "Tulipa Ruiz  (ONErpm/BR) *live*",
                "Àbáse  ft. special guests: Kacsó Hanga &amp; Otis Sandsjö (Analogue Foundation &amp; Oshu Records/HU/D ) *live*"
            )
        eventWithId("3492").artists.map { it.name } shouldContainExactly listOf("Àbáse", "Kacsó Hanga", "Otis Sandsjö")
    }

    @Test
    fun `cuts what an act performs off its name`() {
        // Event 12969, with the venue's typo in the first line.
        val gig =
            """
            <div class="gig"><div class="date">So. <strong>07.02.2027</strong> Doors: 17.00</div>
            <div class="title"><h2><a href="detail.php?id=3637">15 YEARS ONE NIGHT FOR DILLA</a></h2></div>
            <span class="lineup"><p>The Swag  (DE) – perfoms The Shining LP *live*<br />backtracked  (ele.Records/D) – performs The Donuts LP  *live*<br />Marian Tone  (Beatkollektiv/Wedding Soul/D)</p></span></div>
            """.trimIndent()

        scraper
            .scrape(Jsoup.parse(gig, baseUrl), baseUrl)
            .single()
            .artists
            .map { it.name } shouldContainExactly
            listOf("The Swag", "backtracked", "Marian Tone")
    }

    @Test
    fun `bills a sound system's crew by name`() {
        // Event 15226.
        val gig =
            """
            <div class="gig"><div class="date">Fr. <strong>15.01.2027</strong> Doors: 23.00</div>
            <div class="title"><h2><a href="detail.php?id=3661">DUBBLE THE BASS</a></h2></div>
            <span class="lineup"><p>King David Soundsystem with Puppa D. at the controls feat. on the mic Fyah Bantu &amp; Joseph "Still Cool" Blue <br />Masada Soundsystem with Dub Jewel, RiddimBwoy, Forward Sisters, Tom Tom &amp; Señor W on the decks feat. Longfingah on the mic<br /></p></span></div>
            """.trimIndent()

        scraper
            .scrape(Jsoup.parse(gig, baseUrl), baseUrl)
            .single()
            .artists
            .map { it.name } shouldContainExactly
            listOf(
                "King David Soundsystem",
                "Puppa D.",
                "Fyah Bantu",
                "Joseph \"Still Cool\" Blue",
                "Masada Soundsystem",
                "Dub Jewel",
                "RiddimBwoy",
                "Forward Sisters",
                "Tom Tom",
                "Señor W",
                "Longfingah"
            )
    }

    @Test
    fun `drops a sound-system rig credit and an old-skool set label`() {
        // Event 1712, as the overview page printed it on 2026-12-18.
        val gig =
            """
            <div class="gig"><span class="date">Fr. <span class='br'><br></span><strong>18.12.2026</strong><br> Doors: 23.59 </span>
            <span class="title">Bass, Dubstep<h2><a href="detail.php?id=3584">DEEP MEDi</a></h2></span>
            <span class="lineup"><p>Bukez Finezt  (DeepMedi/Deadbeats/NextLevel/D)<br />Darkai b2b Cartridge (DeepMedi/UK)<br />Felixculpah   (Manuka/Deep Medi/UK)<br />Goth-Trad Old Skool ft. SGT Pokes (Deep Medi/Back2Chill/JP)<br />JAZ IMSKY   (Secret Sonic Shaman Society/Deep Medi/UK)<br /></p></span><span class="box">
            </span><span class="lineup"><strong>w/ Lion's Den Sound System</strong><em><br /><br />*Vorverkauf 11,30 € - 22,60 € inkl. Gebühren * Abendkasse tba.*</em></span></div>
            """.trimIndent()

        scraper
            .scrape(Jsoup.parse(gig, baseUrl), baseUrl)
            .single()
            .artists
            .map { it.name to it.featuredWithPrevious } shouldContainExactly
            listOf(
                "Bukez Finezt" to false,
                "Darkai b2b Cartridge" to false,
                "Felixculpah" to false,
                "Goth-Trad" to false,
                "SGT Pokes" to true,
                "JAZ IMSKY" to false
            )
    }

    @Test
    fun `keeps a with line that names no sound system, and an act whose whole name is Old School`() {
        val gig =
            """
            <div class="gig"><div class="date">Sa. <strong>19.12.2026</strong> Doors: 23.00</div>
            <div class="title"><h2><a href="detail.php?id=3585">DUB NIGHT</a></h2></div>
            <span class="lineup"><p>Mala Old School Set (UK)<br />Old School<br />w/ Scion (DE)<br />w/Masada Soundsystem<br /></p></span></div>
            """.trimIndent()

        scraper
            .scrape(Jsoup.parse(gig, baseUrl), baseUrl)
            .single()
            .artists
            .map { it.name } shouldContainExactly
            listOf("Mala", "Old School", "Scion")
    }
}
