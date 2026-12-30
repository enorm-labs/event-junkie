package de.norm.events.scraper.crackbellmer

import de.norm.events.common.BERLIN
import de.norm.events.event.ArtistRole
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.fixtureDocument
import de.norm.events.scraper.fixtureText
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime

/**
 * Uses a real programme snapshot under two fixed clocks. The listing carries about a month of
 * already-passed nights, so the capture-date clock exercises the cutoff while an earlier one keeps
 * the whole snapshot visible — which is the only way to assert against the July nights, where most
 * of the venue's odd lineup spellings sit.
 */
class CrackBellmerOverviewPageScraperTest {
    /** The fixture's capture date, so the past-event cutoff is stable. */
    private val captureDate: Clock = Clock.fixed(Instant.parse("2026-08-04T10:00:00Z"), BERLIN)

    /** Before the earliest night in the fixture, so nothing is dropped as past. */
    private val beforeProgramme: Clock = Clock.fixed(Instant.parse("2026-07-01T10:00:00Z"), BERLIN)

    private val sourceUrl = "https://www.crackbellmer.de/program/this-month"
    private val upcoming = scrape(captureDate)
    private val everything = scrape(beforeProgramme)

    private fun scrape(clock: Clock): List<ScrapedEvent> =
        CrackBellmerOverviewPageScraper(clock).scrape(fixtureDocument("crackbellmer/crackbellmer-overview.html", sourceUrl), sourceUrl)

    private fun List<ScrapedEvent>.on(
        date: LocalDate,
        title: String
    ): ScrapedEvent = first { it.eventDate == date && it.title == title }

    @Test
    fun `keeps only the upcoming nights of the listing`() {
        // The three month tabs serve one list holding the whole programme, past nights included.
        upcoming shouldHaveSize 27
        upcoming.first().eventDate shouldBe LocalDate.of(2026, 8, 4)
        upcoming.last().eventDate shouldBe LocalDate.of(2026, 8, 30)
    }

    @Test
    fun `parses a fully populated night`() {
        val night = everything.on(LocalDate.of(2026, 8, 7), "BLURRY VISION")
        night.startTime shouldBe LocalTime.of(22, 0)
        night.eventType shouldBe "PARTY"
        night.genre shouldBe "House, Techno"
        night.sourceUrl shouldBe "https://www.crackbellmer.de/events/blurry-vision-761be"
        night.sourceId shouldBe "crack_bellmer:blurry-vision-761be"
        night.imageUrl shouldBe
            "https://cdn.prod.website-files.com/6881e4d575c26002129503dc/" +
            "6a67568636e04c52937da081_a20146767d979d0e4ed096b1d1f8609c538a4802.webp"
        night.artists.map { it.name } shouldContainExactly listOf("Hitomi (An toi)", "MLE", "Selessa T", "Viénce", "Otal")
        // The venue publishes none of these anywhere on the site.
        night.doorsTime.shouldBeNull()
        night.ticketUrl.shouldBeNull()
        night.pricePresale.shouldBeNull()
    }

    @Test
    fun `reads the year from the data-date attribute`() {
        // The rendered calendar column spells this night "Sun . 30 . 8 ." — day and month only.
        everything.on(LocalDate.of(2026, 8, 30), "DYKE GOTH NIGHT").sourceId shouldBe "crack_bellmer:dyke-goth-night-b47f9"
    }

    @Test
    fun `nulls the Webflow placeholder poster`() {
        everything.on(LocalDate.of(2026, 8, 20), "PULSO").imageUrl.shouldBeNull()
    }

    @Test
    fun `skips the venue's closed-day entries`() {
        // 9 July is a "CLOSED" entry in the listing; the other 66 items carry 8 bar openings and 58 nights.
        everything shouldHaveSize 58
        everything.map { it.title } shouldNotContain "CLOSED"
    }

    @Test
    fun `skips the bar's opening hours`() {
        // Event 4901: "BELLMER BAR" at 19:00, no genre and no lineup, on most Thursdays to Saturdays.
        everything.map { it.title } shouldNotContain "BELLMER BAR"
    }

    @Test
    fun `types a night from its genre line when the title carries no cue`() {
        everything.on(LocalDate.of(2026, 7, 24), "CHANDELIER: KRUSIMUSI").let {
            it.genre shouldBe "Concert meets Pub Quiz"
            it.eventType shouldBe "QUIZ"
        }
    }

    @Test
    fun `defaults a cue-less night to a party`() {
        everything.on(LocalDate.of(2026, 8, 13), "ỌGBỌ × SIMBIOSIS").eventType shouldBe "PARTY"
    }

    @Test
    fun `splits a comma-separated billing and marks the live act`() {
        val night = everything.on(LocalDate.of(2026, 8, 4), "BELLMER BALBOA")
        // "Practically Married Quartet (live)" — the marker sets the role and leaves the name.
        night.artists.map { it.name to it.role } shouldContainExactly listOf("Practically Married Quartet" to ArtistRole.LIVE)
    }

    @Test
    fun `reads the host and the acts they play with`() {
        // "hosted by Nicole M Pikole w/ KumKween & Slaxy Lexy"
        val night = everything.on(LocalDate.of(2026, 7, 3), "CHANDELIER: JUST ONE DRINK")
        night.artists.map { it.name to it.role } shouldContainExactly
            listOf("Nicole M Pikole" to ArtistRole.HEADLINER, "KumKween" to ArtistRole.DJ, "Slaxy Lexy" to ArtistRole.DJ)
    }

    @Test
    fun `strips the trailing host annotation`() {
        val night = everything.on(LocalDate.of(2026, 8, 28), "CHANDELIER: CULT OF DRAG")
        night.artists.first().name shouldBe "Fagatta"
        night.artists.first().role shouldBe ArtistRole.HEADLINER
    }

    @Test
    fun `opens a slot for each side of a b2b billing`() {
        // "Hyperbole b2b Mobutai, Anjawah b2b NeZoomie, KAT:10"
        val night = everything.on(LocalDate.of(2026, 7, 31), "LIFTED ✧ STAYGOLD ✧ RUMORE")
        night.artists.map { it.name to it.b2bWithPrevious } shouldContainExactly
            listOf("Hyperbole" to false, "Mobutai" to true, "Anjawah" to false, "NeZoomie" to true, "KAT:10" to false)
    }

    @Test
    fun `keeps a band name whose conjunction is not a co-bill`() {
        // "Ali Affleck & The Traveling Janes (live)" is one act, not two.
        val night = everything.on(LocalDate.of(2026, 7, 7), "BELLMER BALBOA")
        night.artists.map { it.name } shouldContainExactly listOf("Ali Affleck & The Traveling Janes")
    }

    @Test
    fun `drops the venue's lineup fillers`() {
        // A withheld lineup, a bare "tba", and the open-decks night's activity list are not acts.
        everything.on(LocalDate.of(2026, 8, 29), "STAY TOXIC").artists.shouldBeEmpty()
        everything.on(LocalDate.of(2026, 8, 30), "DYKE GOTH NIGHT").artists.shouldBeEmpty()
        everything.on(LocalDate.of(2026, 8, 5), "OPEN DECKS FOR FLINTA* PING PONG FOR ALL").artists.shouldBeEmpty()
        everything.on(LocalDate.of(2026, 7, 8), "OPEN DECKS FOR FLINTA* - PING PONG FOR ALL").artists.shouldBeEmpty()
        // "… Steele and open decks slot" keeps the DJ and drops the slot.
        everything.on(LocalDate.of(2026, 7, 10), "RAMA FOREVER").artists.map { it.name } shouldContainExactly
            listOf("Somme F`arris", "Sherø Triqi", "Steele")
    }

    @Test
    fun `drops a withheld lineup however the venue spells it`() {
        lineupOfStayToxic("Spntaneous :)").shouldBeEmpty()
        lineupOfStayToxic("Spontaneous").shouldBeEmpty()
        lineupOfStayToxic("Smuda, cupidstunt") shouldContainExactly listOf("Smuda", "cupidstunt")
    }

    @Test
    fun `drops a crew whose acts are still to be announced (event 15850)`() {
        lineupOfStayToxic("Mit Dir Allstars (TBA)").shouldBeEmpty()
        lineupOfStayToxic("Smuda, Mit Dir Allstars (tba)") shouldContainExactly listOf("Smuda")
    }

    @Test
    fun `drops the more an open-ended billing ends on`() {
        // https://www.crackbellmer.de/events/inline-x-stories-of-her (#3748)
        lineupOfStayToxic("Ôneyra, Degen, Unikhatu, Rovin, X Tin, Gio, Pink Panther, Linda Shiro &amp; more") shouldContainExactly
            listOf("Ôneyra", "Degen", "Unikhatu", "Rovin", "X Tin", "Gio", "Pink Panther", "Linda Shiro")
    }

    @Test
    fun `keeps a name the venue writes with brackets`() {
        // https://www.crackbellmer.de/events/holyshift-vii (#3748): `(K` is not an unclosed annotation.
        lineupOfStayToxic("Aphty Khéa, Vibrant as Fu)(K, TBC") shouldContainExactly listOf("Aphty Khéa", "Vibrant as Fu)(K")
        lineupOfStayToxic("Fagatta (Host), Rovin (Live)") shouldContainExactly listOf("Fagatta", "Rovin")
    }

    @Test
    fun `splits a bullet list the venue flattened onto the lineup line (event 18936)`() {
        // https://www.crackbellmer.de/events/wilde-mohre (#7700)
        val wildeMoehre = listOf("Souphlé", "jännis", "Leevey", "Marius Reische", "music shapes reality")
        lineupOfStayToxic("Souphlé- jännis- Leevey- Marius Reische- music shapes reality") shouldContainExactly wildeMoehre
        lineupOfStayToxic("- Souphlé- jännis- Leevey- Marius Reische- music shapes reality") shouldContainExactly wildeMoehre
    }

    @Test
    fun `splits an en-dash or a dot bullet list`() {
        lineupOfStayToxic("– Souphlé– jännis– Leevey") shouldContainExactly listOf("Souphlé", "jännis", "Leevey")
        lineupOfStayToxic("• Souphlé • jännis•Leevey") shouldContainExactly listOf("Souphlé", "jännis", "Leevey")
    }

    @Test
    fun `keeps a hyphen inside a name and a single bulleted act`() {
        lineupOfStayToxic("Jean-Luc- Anna-Lena") shouldContainExactly listOf("Jean-Luc", "Anna-Lena")
        lineupOfStayToxic("- Souphlé") shouldContainExactly listOf("Souphlé")
        lineupOfStayToxic("Souphlé-") shouldContainExactly listOf("Souphlé")
    }

    @Test
    fun `skips an empty bullet`() {
        lineupOfStayToxic("Souphlé- - jännis- ") shouldContainExactly listOf("Souphlé", "jännis")
    }

    /** The 29 August night with its withheld `Secret Line-Up` replaced by [lineup]. */
    private fun lineupOfStayToxic(lineup: String): List<String> {
        val html =
            fixtureText(
                "crackbellmer/crackbellmer-overview.html"
            ).replace("fs-list-field=\"lineup\">Secret Line-Up<", "fs-list-field=\"lineup\">$lineup<")
        return CrackBellmerOverviewPageScraper(beforeProgramme)
            .scrape(Jsoup.parse(html, sourceUrl), sourceUrl)
            .on(LocalDate.of(2026, 8, 29), "STAY TOXIC")
            .artists
            .map { it.name }
    }

    @Test
    fun `skips a workshop and the collectives on its panel`() {
        // Event 14657 (#5276): a panel and skill-sharing tables, its lineup field naming the collectives on the panel.
        val nights =
            stayToxicReplacedBy(
                title = "FLINTA* Soundsystem Community & Infrastructure Workshop",
                lineup = "Angel Audio, Femme Bass Mafia, Garage Girls"
            )
        nights.map { it.sourceId } shouldNotContain STAY_TOXIC_ID
        nights.flatMap { it.artists }.map { it.name } shouldNotContain "Femme Bass Mafia"
        stayToxicReplacedBy(title = "dj workshops for beginners").map { it.sourceId } shouldNotContain STAY_TOXIC_ID
    }

    @Test
    fun `keeps a party that names a workshop outside its title`() {
        val night =
            stayToxicReplacedBy(genre = "Techno, Workshop Floor", lineup = "Workshop Crew, Selessa T")
                .first { it.sourceId == STAY_TOXIC_ID }
        night.title shouldBe "STAY TOXIC"
        night.eventType shouldBe "PARTY"
        night.artists.map { it.name } shouldContainExactly listOf("Workshop Crew", "Selessa T")
        // Word-bounded: a title that only contains the letters is not a workshop.
        stayToxicReplacedBy(title = "WORKSHOPPED").map { it.sourceId } shouldContain STAY_TOXIC_ID
    }

    /** The whole listing, with the 29 August night's [title], [genre] and [lineup] replaced. */
    private fun stayToxicReplacedBy(
        title: String = "STAY TOXIC",
        genre: String = "House, Techno",
        lineup: String = "Secret Line-Up"
    ): List<ScrapedEvent> {
        val document = fixtureDocument("crackbellmer/crackbellmer-overview.html", sourceUrl)
        val item = document.selectFirst(".event-item:has(a[href=/events/stay-toxic])") ?: error("No STAY TOXIC item")
        item.selectFirst("[fs-list-field=title]")?.text(title)
        item.selectFirst("[fs-list-field=genre]")?.text(genre)
        item.selectFirst("[fs-list-field=lineup]")?.text(lineup)
        return CrackBellmerOverviewPageScraper(beforeProgramme).scrape(document, sourceUrl)
    }

    @Test
    fun `returns no events for a page without a programme`() {
        val document = Jsoup.parse("<html><body><main></main></body></html>", sourceUrl)
        CrackBellmerOverviewPageScraper(captureDate).scrape(document, sourceUrl).shouldBeEmpty()
    }

    private companion object {
        const val STAY_TOXIC_ID = "crack_bellmer:stay-toxic"
    }
}
