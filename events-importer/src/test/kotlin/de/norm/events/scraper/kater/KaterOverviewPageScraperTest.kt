package de.norm.events.scraper.kater

import de.norm.events.event.ArtistRole
import de.norm.events.scraper.AcceptedLimitations
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.fixtureDocument
import de.norm.events.scraper.fixtureText
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.jsoup.Jsoup
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/**
 * Unit tests for [KaterOverviewPageScraper].
 *
 * Uses a real homepage snapshot pinned to a fixed clock, since the venue's dates carry a weekday
 * but no year. The behaviour worth pinning is the lineup rule: only a summary carrying the venue's
 * `____` floor rule is read as a lineup, so the garden evenings, the film night and the residency's
 * schedule prose yield no artists at all. A second snapshot, from 2026-12-17, holds a cinema night's `Einlass` line.
 */
class KaterOverviewPageScraperTest {
    /** Pinned to the fixture's capture date so the weekday-based year inference is stable. */
    private val clock: Clock = Clock.fixed(Instant.parse("2026-08-01T10:00:00Z"), ZoneId.of("Europe/Berlin"))
    private val scraper = KaterOverviewPageScraper(clock)
    private val baseUrl = "https://www.katerclub.de/"
    private lateinit var events: List<ScrapedEvent>

    @BeforeEach
    fun setUp() {
        events = scraper.scrape(fixtureDocument("kater/kater-overview.html", baseUrl), baseUrl)
    }

    private fun event(id: String): ScrapedEvent = events.first { it.sourceId == "kater:$id" }

    @Test
    fun `stores every club night Techno, House and leaves a screening untagged`() {
        val stored = AcceptedLimitations.withHouseGenre(EventSource.KATER, events)
        stored.filter { it.eventType == "PARTY" }.map { it.genre }.distinct() shouldBe listOf("Techno, House")
        stored.filter { it.eventType == "SCREENING" }.all { it.genre == null } shouldBe true
    }

    @Test
    fun `extracts every event article, ignoring the resident and awareness posts`() {
        // The page also renders 20 `.resident` and 2 `.awareness` articles in the same markup.
        events shouldHaveSize 26
    }

    @Test
    fun `assigns each event a unique sourceId`() {
        events.map { it.sourceId }.distinct() shouldHaveSize events.size
    }

    @Test
    fun `parses a club night with its floors and DJs`() {
        val night = event("1885")
        night.title shouldBe "Kater x Wabi-Sabi & Flirt Records"
        night.eventType shouldBe "PARTY"
        // "Sa. 01.08 22:00 — So. 02.08 10:00": both halves, each year inferred from its weekday (ADR-029).
        night.eventDate shouldBe LocalDate.of(2026, 8, 1)
        night.startTime shouldBe LocalTime.of(22, 0)
        night.endDate shouldBe LocalDate.of(2026, 8, 2)
        night.endTime shouldBe LocalTime.of(10, 0)
        night.sourceUrl shouldBe "https://www.katerclub.de/#event-1885"
        night.ticketUrl shouldBe "https://de.ra.co/events/2466351"
        night.artists shouldContainExactly
            listOf(
                ScrapedArtist("Cabizbajo", ArtistRole.DJ, "HOPPER"),
                ScrapedArtist("Damon Jee", ArtistRole.DJ, "HOPPER"),
                ScrapedArtist("KALEA", ArtistRole.DJ, "HOPPER"),
                ScrapedArtist("Cosmic Cherry", ArtistRole.DJ, "ACID BOGEN"),
                ScrapedArtist("Daraio", ArtistRole.DJ, "ACID BOGEN"),
                ScrapedArtist("Andrea Fiorito", ArtistRole.DJ, "ACID BOGEN", b2bWithPrevious = true),
                // `Saturday by Muting The Noise` sits between the acts: a floor heading, never a DJ (#1679).
                ScrapedArtist("Mystigrix", ArtistRole.DJ, "ACID BOGEN"),
                ScrapedArtist("Josiane", ArtistRole.DJ, "ACID BOGEN", b2bWithPrevious = true),
                ScrapedArtist("TDKK", ArtistRole.DJ, "ACID BOGEN"),
                // Billed `Vovolectr0 [LIVE]` (#5487).
                ScrapedArtist("Vovolectr0", ArtistRole.LIVE, "ACID BOGEN")
            )
    }

    // Production billed `Saturday night`, `by Kater`, `by Fridas Pier` and `GYMie Kater + Rave Olympiad` as DJs (#1843).
    @Test
    fun `reads a bare weekday heading and a wrapped floor credit as no act`() {
        val html =
            """
            <article class="post-1 event type-event" id="event-1">
                <header class="entry-header"><h2 class="toggle-article">
                    <span class="date-header">09.10.</span><span class="date-title">FOREVER 25</span>
                </h2></header>
                <div class="entry-summary">
                    <p>Fr. 09.10 23:00 — So. 11.10 12:00</p>
                    <p>__________________<br/>
                        HOPPER<br/>
                        by Fridas Pier</p>
                    <p>Nümphe<br/>
                        Saturday night<br/>
                        GYMie Kater + Rave Olympiad<br/>
                        Adri Tüde</p>
                </div>
            </article>
            """.trimIndent()

        val artists = scraper.scrape(Jsoup.parse(html, baseUrl), baseUrl).single().artists

        artists.map { it.name } shouldContainExactly listOf("Nümphe", "Adri Tüde")
    }

    // FOREVER 25 billed its `SPECIALS` block, `Chapeau Club` and `Katerobics`, as DJs (#2967); #event-1778 on 2026-10-09.
    @Test
    fun `bills nobody under a SPECIALS heading and keeps the EXTRA floors`() {
        val html =
            """
            <article class="post-1778 event type-event" id="event-1778">
                <header class="entry-header"><h2 class="toggle-article">
                    <span class="date-header">09.10.</span><span class="date-title">FOREVER 25 curated by Enorm in Form</span>
                </h2></header>
                <div class="entry-summary">
                    <p>Fr. 09.10 22:00 — Mo. 12.10 01:00</p>
                    <p>__________________<br />
                    EXTRA by Enorm in Form</p>
                    <p>Revengedeko<br />
                    __________________<br />
                    EXTRAEXTRA by SUMPFKRÜGE</p>
                    <p>Chief Torkel<br />
                    __________________<br />
                    SPECIALS</p>
                    <p>Chapeau Club<br />
                    GYMie Kater + Rave Olympiad<br />
                    Katerobics</p>
                </div>
            </article>
            """.trimIndent()

        val artists = scraper.scrape(Jsoup.parse(html, baseUrl), baseUrl).single().artists

        artists shouldContainExactly
            listOf(
                ScrapedArtist("Revengedeko", ArtistRole.DJ, "EXTRA"),
                ScrapedArtist("Chief Torkel", ArtistRole.DJ, "EXTRAEXTRA")
            )
    }

    @Test
    fun `reads a specials heading in any case, and bills the floor after it again`() {
        val html =
            """
            <article class="post-2 event type-event" id="event-2">
                <header class="entry-header"><h2 class="toggle-article">
                    <span class="date-header">10.10.</span><span class="date-title">Night</span>
                </h2></header>
                <div class="entry-summary">
                    <p>Sa. 10.10 22:00 — So. 11.10 10:00</p>
                    <p>__________________<br />
                      Specials:  </p>
                    <p>Katerobics<br />
                    __________________<br />
                    HOPPER</p>
                    <p>Mona Moore</p>
                </div>
            </article>
            """.trimIndent()

        val artists = scraper.scrape(Jsoup.parse(html, baseUrl), baseUrl).single().artists

        artists shouldContainExactly listOf(ScrapedArtist("Mona Moore", ArtistRole.DJ, "HOPPER"))
    }

    private fun timedNight(schedule: String) =
        Jsoup.parse(
            """
            <article class="post-1961 event type-event" id="event-1961">
                <header class="entry-header"><h2 class="toggle-article">
                    <span class="date-header">21.11.</span><span class="date-title">Katernacht</span>
                </h2></header>
                <div class="entry-summary">
                    <p>$schedule</p>
                    <p>__________________<br />HOPPER</p>
                    <p>00:00 Gti<br />02:30 Per Hammar b2b Naicet<br />05:00 Hanna Baertig</p>
                    <p>__________________<br />EXTRAEXTRA</p>
                    <p>23:00 Reza Jalilian<br />01:00 Special Guest<br />03:30 – 06:00 Kotelett<br />Nick Ton Pere</p>
                </div>
            </article>
            """.trimIndent(),
            baseUrl
        )

    // Events 5011 and 6777 billed `02:30 Per Hammar` as the act's name.
    @Test
    fun `reads a leading clock as the set's start, per floor and across midnight`() {
        val artists = scraper.scrape(timedNight("Sa. 21.11 22:00 — So. 22.11 10:00"), baseUrl).single().artists

        fun at(time: String) = Instant.parse("2026-11-$time:00Z")
        artists shouldContainExactly
            listOf(
                ScrapedArtist("Gti", ArtistRole.DJ, "HOPPER", setStart = at("21T23:00")),
                ScrapedArtist("Per Hammar", ArtistRole.DJ, "HOPPER", setStart = at("22T01:30")),
                ScrapedArtist("Naicet", ArtistRole.DJ, "HOPPER", setStart = at("22T01:30"), b2bWithPrevious = true),
                ScrapedArtist("Hanna Baertig", ArtistRole.DJ, "HOPPER", setStart = at("22T04:00")),
                ScrapedArtist("Reza Jalilian", ArtistRole.DJ, "EXTRAEXTRA", setStart = at("21T22:00")),
                ScrapedArtist("Kotelett", ArtistRole.DJ, "EXTRAEXTRA", setStart = at("22T02:30")),
                ScrapedArtist("Nick Ton Pere", ArtistRole.DJ, "EXTRAEXTRA")
            )
    }

    @Test
    fun `strips the clock but dates no set on a night longer than one`() {
        val artists = scraper.scrape(timedNight("Sa. 21.11 22:00 — Di. 24.11 14:00"), baseUrl).single().artists

        artists.first() shouldBe ScrapedArtist("Gti", ArtistRole.DJ, "HOPPER")
        artists.mapNotNull { it.setStart }.shouldBeEmpty()
    }

    @Test
    fun `reads an act after the with or and that continues the floor's list`() {
        // Event 14775 (Kater post 1997), from the homepage on 2026-12-03.
        val html =
            """
            <article class="post-1997 event type-event" id="event-1997">
                <header class="entry-header"><h2 class="toggle-article">
                    <span class="date-header">03.12.</span><span class="date-title">Hot Mess with Funky Chicken Club</span>
                </h2></header>
                <div class="entry-summary">
                    <p>Do. 03.12 17:00 — Do. 03.12 23:00</p>
                    <p>3|12<br />
                    __________________<br />
                    ACID BOGEN</p>
                    <p>Funky Chicken Club</p>
                    <p>with Andreas Gessner<br />
                    Eric D. Clark<br />
                    and Gérôme Castell</p>
                    <p>Thursday evenings there’s a Hot Mess in Kater – our evening program running parallel to the HeissaHolzmarkt Winterfestival.<br />
                    Entrance via Kater main entrance. 2€ Kulturbeitrag</p>
                </div>
            </article>
            """.trimIndent()

        val artists = scraper.scrape(Jsoup.parse(html, baseUrl), baseUrl).single().artists

        artists.map { it.name } shouldContainExactly listOf("Funky Chicken Club", "Andreas Gessner", "Eric D. Clark", "Gérôme Castell")
    }

    @Test
    fun `keeps the first word of an act named And or With`() {
        val html =
            """
            <article class="post-1997 event type-event" id="event-1997">
                <header class="entry-header"><h2 class="toggle-article">
                    <span class="date-header">03.12.</span><span class="date-title">Hot Mess</span>
                </h2></header>
                <div class="entry-summary">
                    <p>Do. 03.12 17:00 — Do. 03.12 23:00</p>
                    <p>3|12<br />
                    __________________<br />
                    ACID BOGEN</p>
                    <p>And Also The Trees<br />
                    With Love</p>
                </div>
            </article>
            """.trimIndent()

        val artists = scraper.scrape(Jsoup.parse(html, baseUrl), baseUrl).single().artists

        artists.map { it.name } shouldContainExactly listOf("And Also The Trees", "With Love")
    }

    private fun floorNight(lines: String) =
        Jsoup.parse(
            """
            <article class="post-1980 event type-event" id="event-1980">
                <header class="entry-header"><h2 class="toggle-article">
                    <span class="date-header">04.12.</span><span class="date-title">Kater x 30 Years of Moodmusic</span>
                </h2></header>
                <div class="entry-summary">
                    <p>Fr. 04.12 23:00 — Sa. 05.12 10:00</p>
                    <p>__________________<br />
                    HOPPER</p>
                    <p>$lines</p>
                </div>
            </article>
            """.trimIndent(),
            baseUrl
        )

    // Event 7711 billed the artist `feelx, Wewerka` (#5992); the homepage on 2026-12-04.
    @Test
    fun `bills each DJ of a comma-joined slot at the slot's time`() {
        val artists = scraper.scrape(floorNight("00:00 feelx, Wewerka<br />02:00 Sasse"), baseUrl).single().artists

        artists shouldContainExactly
            listOf(
                ScrapedArtist("feelx", ArtistRole.DJ, "HOPPER", setStart = Instant.parse("2026-12-04T23:00:00Z")),
                ScrapedArtist("Wewerka", ArtistRole.DJ, "HOPPER", setStart = Instant.parse("2026-12-04T23:00:00Z")),
                ScrapedArtist("Sasse", ArtistRole.DJ, "HOPPER", setStart = Instant.parse("2026-12-05T01:00:00Z"))
            )
    }

    @ParameterizedTest
    @CsvSource(
        delimiter = '|',
        value = [
            // A comma in a bracket is the act's own note, and a known act keeps its comma.
            "Clark Kent (deep house, nyc disco) | Clark Kent",
            "Kitty, Daisy & Lewis | Kitty, Daisy & Lewis",
            // A live mark that ends the line covers the acts before the comma too.
            "feelx, Wewerka [LIVE] | feelx;Wewerka",
            "feelx b2b Jepe, Wewerka | feelx;Jepe;Wewerka"
        ]
    )
    fun `splits a slot at a comma between two acts only`(
        line: String,
        expected: String
    ) {
        val artists = scraper.scrape(floorNight(line), baseUrl).single().artists

        artists.map { it.name } shouldContainExactly expected.split(';')
        artists.map { it.role }.distinct() shouldContainExactly listOf(if ("[LIVE]" in line) ArtistRole.LIVE else ArtistRole.DJ)
    }

    @ParameterizedTest
    @CsvSource(
        delimiter = '|',
        value = [
            "1952 | Melbo & Falke",
            "2009 | Crille & Tamalt",
            "2014 | Shuray & Walle"
        ]
    )
    fun `bills a duo that performs under its joint name as one act`(
        postId: String,
        duo: String
    ) {
        val december = KaterOverviewPageScraper(Clock.fixed(Instant.parse("2026-12-17T10:00:00Z"), ZoneId.of("Europe/Berlin")))
        val night =
            december
                .scrape(fixtureDocument("kater/kater-overview-cinema.html", baseUrl), baseUrl)
                .first { it.sourceId == "kater:$postId" }

        val names = night.artists.map { it.name }
        names.filter { it == duo } shouldHaveSize 1
        names.filter { it in duo.split(" & ") }.shouldBeEmpty()
    }

    @ParameterizedTest
    @CsvSource(
        delimiter = '|',
        value = [
            "Adri Tüde & The Bille | Adri Tüde & The Bille",
            "Frieder b2b SD | Frieder;SD",
            "Shuray & Walle b2b Naomi | Shuray & Walle;Naomi",
            // A pair no source confirms as a duo is two DJs.
            "MIMIZAN & Gina Sabatini | MIMIZAN;Gina Sabatini"
        ]
    )
    fun `splits a slot at a b2b and between two separate DJs`(
        line: String,
        expected: String
    ) {
        val artists = scraper.scrape(floorNight(line), baseUrl).single().artists

        artists.map { it.name } shouldContainExactly expected.split(';')
    }

    // Event 12687 billed the artist `… with special guest Heimlich Knüller` (#5992); the homepage on 2026-12-05.
    @ParameterizedTest
    @CsvSource(
        delimiter = '|',
        value = [
            "… with special guest <span class=\"tagify__tag-text\">Heimlich Knüller</span> | Heimlich Knüller",
            "... with special guest Heimlich Knüller | Heimlich Knüller",
            "Special Guests: Heimlich Knüller, Sasse | Heimlich Knüller;Sasse",
            "special guest The Very Long Named Act Here | The Very Long Named Act Here",
            "… and Heimlich Knüller | Heimlich Knüller"
        ]
    )
    fun `bills the act after a special-guest lead`(
        line: String,
        expected: String
    ) {
        val artists = scraper.scrape(floorNight("DJ Taige<br />$line"), baseUrl).single().artists

        artists.map { it.name } shouldContainExactly listOf("DJ Taige") + expected.split(';')
    }

    @Test
    fun `bills nobody for a special guest the venue has not named`() {
        val artists = scraper.scrape(floorNight("DJ Taige<br />… with special guest<br />Special Guest [LIVE]<br />Special Guest"), baseUrl).single().artists

        artists.map { it.name } shouldContainExactly listOf("DJ Taige")
    }

    @Test
    fun `ends a floor at the blurb printed under its DJ`() {
        // Event 11857 (Kater post 1987), from the homepage on 2026-10-29.
        val html =
            """
            <article class="post-1987 event type-event" id="event-1987">
                <header class="entry-header"><h2 class="toggle-article">
                    <span class="date-header">13.11.</span><span class="date-title">Hot Mess with Gallinger</span>
                </h2></header>
                <div class="entry-summary">
                    <p>Fr. 13.11 17:00 — Fr. 13.11 22:00</p>
                    <p>__________________<br />
                    ACID BOGEN</p>
                    <p>Gallinger</p>
                    <p>Friday evenings there’s a Hot Mess in Kater – our evening program running parallell to the HeissaHolzmarkt Winterfestival.<br />
                    This time we invite Gallinger for some bouncy, minimal vinyl selections.<br />
                    Music from 17-22h before the night continues with Tipping Point<br />
                    Entrance via Holzmarkt: 3€ Kulturbeitrag</p>
                </div>
            </article>
            """.trimIndent()

        val artists = scraper.scrape(Jsoup.parse(html, baseUrl), baseUrl).single().artists

        artists shouldContainExactly listOf(ScrapedArtist("Gallinger", ArtistRole.DJ, "ACID BOGEN"))
    }

    @Test
    fun `bills the performer behind a performance credit and nobody for a vocals credit`() {
        // Event 17572 (Kater post 2016), from the homepage on 2026-12-10.
        val html =
            """
            <article class="post-2016 event type-event" id="event-2016">
                <header class="entry-header"><h2 class="toggle-article">
                    <span class="date-header">11.12.</span><span class="date-title">Hot Mess with Kimono  LuLu</span>
                </h2></header>
                <div class="entry-summary">
                    <p>Fr. 11.12 17:00 — Fr. 11.12 22:00</p>
                    <p>11|12<br />
                    __________________<br />
                    ACID BOGEN</p>
                    <p>GregOrMarvel ft. Live Vocals &amp; Performance by Boy Sim<br />
                    TheoGM [DJ &amp; Live Rap]<br />
                    TIASZ</p>
                    <p>Die LuLu-Family bringt noch mal ein bisschen Sommer in den Dezember:<br />
                    &#8230; im gute LauneLuluStyle reisen wir durch groovigen HouseTracks und einige Überraschungen</p>
                </div>
            </article>
            """.trimIndent()

        val artists = scraper.scrape(Jsoup.parse(html, baseUrl), baseUrl).single().artists

        artists.map { it.name } shouldContainExactly listOf("GregOrMarvel", "Boy Sim", "TheoGM", "TIASZ")
    }

    @Test
    fun `bills nobody for a floor's tagline or an act's presents line, and keeps the floor`() {
        // Event 11760 (Kater post 1983), from the homepage on 2026-12-08 (#6209).
        val html =
            """
            <article class="post-1983 event type-event" id="event-1983">
                <header class="entry-header"><h2 class="toggle-article">
                    <span class="date-header">18.12.</span><span class="date-title">Kater x Multinotes</span>
                </h2></header>
                <div class="entry-summary">
                    <p>Fr. 18.12 17:00 — Fr. 18.12 22:00</p>
                    <p>__________________<br />
                    HOT MESS (17:00-22:00, 3€ entry)<br />
                    a winter evening dance series<br />
                    Ruede Hagelstein<br />
                    presents „Alles Vinyl oder was?“ (Musik &amp; Vinylmarkt)</p>
                </div>
            </article>
            """.trimIndent()

        val artists = scraper.scrape(Jsoup.parse(html, baseUrl), baseUrl).single().artists

        artists shouldContainExactly listOf(ScrapedArtist("Ruede Hagelstein", ArtistRole.DJ, "HOT MESS (17:00-22:00, 3€ entry)"))
    }

    @ParameterizedTest
    @CsvSource(
        delimiter = '|',
        value = [
            // Lower case only: a capitalised article or verb opens an act's name.
            "A Guy Called Gerald | A Guy Called Gerald",
            "Presents Of Mind | Presents Of Mind",
            // Fewer than three words is a lower-case act, as `feelx` is.
            "a dj | a dj",
            "an evening of acid house | ",
            "pres. Vinyl Only | "
        ]
    )
    fun `reads a floor note in lower case only, and only from three words`(
        line: String,
        expected: String?
    ) {
        val artists = scraper.scrape(floorNight("DJ Taige<br />$line<br />Sasse"), baseUrl).single().artists

        artists.map { it.name } shouldContainExactly listOf("DJ Taige") + listOfNotNull(expected) + "Sasse"
    }

    @Test
    fun `keeps a floor whose b2b slot ends in a dotted name, and marks a featured guest`() {
        // Event 12959 (Kater post 1993), from the homepage on 2026-11-25 (#5501).
        val html =
            """
            <article class="post-1993 event type-event" id="event-1993">
                <header class="entry-header"><h2 class="toggle-article">
                    <span class="date-header">10.12.</span><span class="date-title">Shebanese à la Kater</span>
                </h2></header>
                <div class="entry-summary">
                    <p>Do. 10.12 17:00 — Fr. 11.12 06:00</p>
                    <p>10|12 – 11|12<br />
                    __________________<br />
                    ACID BOGEN</p>
                    <p>Aladdin b2b Phillip S.<br />
                    der Ackermann b2b Onix<br />
                    Dirty Hands b2b Mombaseo<br />
                    HANNAHHANSEN b2b TRVS25<br />
                    Kleingeld-Diskothek b2b La Flaca<br />
                    Nÿx b2b Shurti<br />
                    The Ralf feat. Pam, Aldarwish الدرويش &amp; Yukira [Live]</p>
                    <p>Entrance from 17:00 – 20:00 via Holzmarkt (2€ Kulturbeitrag)<br />
                    from 20:00 via Kater main entrance (10€)</p>
                </div>
            </article>
            """.trimIndent()

        val artists = scraper.scrape(Jsoup.parse(html, baseUrl), baseUrl).single().artists

        val djs =
            listOf(
                "Aladdin",
                "Phillip S.",
                "der Ackermann",
                "Onix",
                "Dirty Hands",
                "Mombaseo",
                "HANNAHHANSEN",
                "TRVS25",
                "Kleingeld-Diskothek",
                "La Flaca",
                "Nÿx",
                "Shurti"
            )
        val live = listOf("The Ralf", "Pam", "Aldarwish الدرويش", "Yukira")
        artists shouldContainExactly
            djs.mapIndexed { index, dj -> ScrapedArtist(dj, ArtistRole.DJ, "ACID BOGEN", b2bWithPrevious = index % 2 == 1) } +
            live.map { ScrapedArtist(it, ArtistRole.LIVE, "ACID BOGEN", featuredWithPrevious = it == "Pam") }
    }

    // Event 19963 (Kater post 2019) billed `Sophunky &`; the homepage on 2026-12-20 (#6986).
    @Test
    fun `drops the ampersand a b2b line ends in`() {
        val line = "Laura Lore b2b Annergy b2b Juicy B b2b Sofia Clonn b2b Sophunky &amp;"

        val artists = scraper.scrape(floorNight(line), baseUrl).single().artists

        artists.map { it.name } shouldContainExactly listOf("Laura Lore", "Annergy", "Juicy B", "Sofia Clonn", "Sophunky")
    }

    @Test
    fun `strips the presenter suffix so a floor groups across nights`() {
        // The rule reads "ACID BOGEN by Wabi-Sabi & Flirt Records" on this night and plain
        // "ACID BOGEN" on others; both must land on the same stage.
        event("1885").artists.map { it.stage }.distinct() shouldContainExactly listOf("HOPPER", "ACID BOGEN")
        event("1887").artists.map { it.stage }.distinct() shouldContainExactly listOf("HOPPER", "ACID BOGEN")
    }

    @Test
    fun `derives no artists from a summary that is prose rather than a lineup`() {
        // "every tuesday * 18:00 – 01:00 *", "free entry till 20:00", "(deep house, nyc disco)" —
        // reading these as acts is exactly what the floor-rule requirement prevents.
        val funkyChicken = event("1908")
        funkyChicken.title shouldBe "The Funky Chicken Club"
        funkyChicken.artists.shouldBeEmpty()
        funkyChicken.description.shouldNotBeNull() shouldContain "every tuesday"
    }

    @Test
    fun `derives no artists from the film night's synopsis`() {
        val cinema = events.first { it.title == "Nomadenkino" }
        cinema.artists.shouldBeEmpty()
        cinema.description.shouldNotBeNull() shouldContain "EINE GESCHICHTE VON LIEBE UND FINSTERNIS"
    }

    @Test
    fun `flags a free-entry evening from its blurb`() {
        val garden = event("1886")
        garden.title shouldBe "Katergarten"
        garden.free shouldBe true
        // "Sa. 01.08 17:00 — Sa. 01.08 22:00": an end on the same day stays on it.
        garden.startTime shouldBe LocalTime.of(17, 0)
        garden.endDate shouldBe LocalDate.of(2026, 8, 1)
        garden.endTime shouldBe LocalTime.of(22, 0)
        garden.artists.shouldBeEmpty()
    }

    @Test
    fun `leaves an event without a free-entry phrase unflagged`() {
        event("1885").free shouldBe false
    }

    @Test
    fun `does not flag a time-limited free entry as a free event`() {
        // The Tuesday residency reads "free entry till 20:00" — free for two hours, not free.
        val funkyChicken = event("1908")
        funkyChicken.description.shouldNotBeNull() shouldContain "free entry till 20:00"
        funkyChicken.free shouldBe false
    }

    @Test
    fun `bills a duo by its name instead of splitting it at its members`() {
        // "Double Penetration (FLOWWW b2b Joe Cleen)" is one act, not two; the bracket names its members.
        val names = events.flatMap { it.artists }.map { it.name }
        names.contains("Double Penetration") shouldBe true
        names.none { it == "Double Penetration (FLOWWW" } shouldBe true
    }

    @Test
    fun `publishes no prices or images anywhere`() {
        events.all { it.pricePresale == null && it.priceBoxOffice == null && it.imageUrl == null } shouldBe true
    }

    @Test
    fun `infers the year across the turn into the next calendar year`() {
        // The listing runs from August into the following spring with no year printed anywhere.
        events.map { it.eventDate } shouldBe events.map { it.eventDate }.sorted()
        events.first().eventDate shouldBe LocalDate.of(2026, 8, 1)
    }

    @Test
    fun `types a night as a party by default`() {
        events.count { it.eventType == "PARTY" } shouldBe events.size - events.count { it.eventType == "SCREENING" }
        event("1885").eventType shouldBe "PARTY"
    }

    @Test
    fun `returns no events for a page without event articles`() {
        scraper.scrape(Jsoup.parse("<html><body><main></main></body></html>", baseUrl), baseUrl).shouldBeEmpty()
    }

    @Test
    fun `leaves the description null when the summary is only a lineup`() {
        event("1885").description.shouldBeNull()
    }

    // Ten upcoming nights stored only their date as the description (#5506).
    @ParameterizedTest
    @CsvSource(
        "3|12,",
        "10|12 – 11|12,",
        "10|12 – 11|12<br />Kuchen ab 20 Uhr, Kuchen ab 20 Uhr",
        "24|7 open, 24|7 open"
    )
    fun `stores no bare date line as the description`(
        blurb: String,
        expected: String?
    ) {
        val html =
            """
            <article class="post-1993 event type-event" id="event-1993">
                <header class="entry-header"><h2 class="toggle-article">
                    <span class="date-header">10.12.</span><span class="date-title">Shebanese à la Kater</span>
                </h2></header>
                <div class="entry-summary">
                    <p>Do. 10.12 17:00 — Fr. 11.12 06:00</p>
                    <p>$blurb<br />
                    __________________<br />
                    ACID BOGEN</p>
                    <p>Onix</p>
                </div>
            </article>
            """.trimIndent()

        val night = scraper.scrape(Jsoup.parse(html, baseUrl), baseUrl).single()

        night.description shouldBe expected
        night.artists shouldContainExactly listOf(ScrapedArtist("Onix", ArtistRole.DJ, "ACID BOGEN"))
    }

    @Test
    fun `reads the rare flyer the summary carries inline`() {
        // Seifentheater: KASSANDRA, from the homepage on 2026-09-30.
        val html = fixtureText("kater/kater-overview-inline-flyer.html")
        val baseUrl = "https://www.katerclub.de/"
        KaterOverviewPageScraper().scrape(Jsoup.parse(html, baseUrl), baseUrl).first().imageUrl shouldBe
            "https://www.katerclub.de/wp-content/uploads/2026/09/Kassandra-Facebook-Beitrag-300x300.jpeg"
    }

    @Test
    fun `reads a cinema night's Einlass line as doors, start and box-office price`() {
        val cinemaScraper = KaterOverviewPageScraper(Clock.fixed(Instant.parse("2026-12-17T10:00:00Z"), ZoneId.of("Europe/Berlin")))
        val night =
            cinemaScraper
                .scrape(fixtureDocument("kater/kater-overview-cinema.html", baseUrl), baseUrl)
                .first { it.sourceId == "kater:1975" }

        night.title shouldContain "Nomadenkino"
        night.doorsTime shouldBe LocalTime.of(19, 0)
        night.startTime shouldBe LocalTime.of(20, 0)
        night.priceBoxOffice shouldBe BigDecimal("10")
        night.priceNote shouldBe "Eintritt 10 € / ermäßigt 7 €"
    }

    @Test
    fun `keeps the span's start and reads no price on a night without an Einlass line`() {
        val cinemaScraper = KaterOverviewPageScraper(Clock.fixed(Instant.parse("2026-12-17T10:00:00Z"), ZoneId.of("Europe/Berlin")))
        val others =
            cinemaScraper
                .scrape(fixtureDocument("kater/kater-overview-cinema.html", baseUrl), baseUrl)
                .filter { it.sourceId != "kater:1975" }

        others.map { it.doorsTime }.distinct() shouldContainExactly listOf(null)
        others.map { it.priceBoxOffice }.distinct() shouldContainExactly listOf(null)
    }

    @Test
    fun `reads doors alone from an Einlass line without Beginn or a figure`() {
        val html =
            """
            <article class="post-3 event type-event" id="event-3">
            <header class="entry-header"><h2 class="toggle-article">
            <span class="date-header">10.10.</span><span class="date-title">Garden</span></h2></header>
            <div class="entry-summary">
            <p>Sa. 10.10 16:00 — Sa. 10.10 22:00</p>
            <p>Einlass 16:00, Eintritt frei</p>
            </div>
            </article>
            """.trimIndent()

        val night = scraper.scrape(Jsoup.parse(html, baseUrl), baseUrl).single()

        night.doorsTime shouldBe LocalTime.of(16, 0)
        night.startTime shouldBe LocalTime.of(16, 0)
        night.priceBoxOffice.shouldBeNull()
        night.priceNote.shouldBeNull()
    }
}
