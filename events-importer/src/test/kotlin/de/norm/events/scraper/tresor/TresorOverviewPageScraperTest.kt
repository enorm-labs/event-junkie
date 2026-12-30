package de.norm.events.scraper.tresor

import de.norm.events.event.ArtistRole
import de.norm.events.scraper.AcceptedLimitations
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.fixtureDocument
import de.norm.events.scraper.stripArtistSuffix
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import org.jsoup.Jsoup
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.time.LocalDate

/**
 * Uses a real `/club/events/` snapshot. The listing already groups each night's DJs by floor in the
 * markup, so most of these tests pin the two places judgement was still needed: reducing a branded
 * floor label to the room it names, and dropping the venue's `???` placeholder.
 */
class TresorOverviewPageScraperTest {
    private val scraper = TresorOverviewPageScraper()
    private val baseUrl = "https://tresorberlin.com/club/events/"
    private lateinit var events: List<ScrapedEvent>

    @BeforeEach
    fun setUp() {
        events = scraper.scrape(fixtureDocument("tresor/tresor-events.html", baseUrl), baseUrl)
    }

    private fun event(slug: String): ScrapedEvent = events.first { it.sourceId == "tresor:$slug" }

    @Test
    fun `extracts every event item`() {
        events shouldHaveSize 30
        events.map { it.sourceId }.distinct() shouldHaveSize 30
    }

    @Test
    fun `takes the date from the permalink, since the card prints no year`() {
        val klubnacht = event("20260801-tresor-klubnacht")
        klubnacht.title shouldBe "Tresor Klubnacht"
        klubnacht.eventType shouldBe "PARTY"
        klubnacht.eventDate shouldBe LocalDate.of(2026, 8, 1)
        klubnacht.sourceUrl shouldBe "https://tresorberlin.com/event/20260801-tresor-klubnacht/"
        events.none { it.eventDate == LocalDate.MIN } shouldBe true
    }

    @Test
    fun `stores every night Techno, since every room programmes it and the site names no style`() {
        AcceptedLimitations.withHouseGenre(EventSource.TRESOR, events).map { it.genre }.distinct() shouldBe listOf("Techno")
    }

    @Test
    fun `groups the DJs by the floor the markup already assigns them`() {
        event("20260801-tresor-klubnacht").artists shouldContainExactly
            listOf(
                ScrapedArtist("Hypnotic Black Magic", ArtistRole.DJ, "Tresor"),
                ScrapedArtist("Developer", ArtistRole.DJ, "Tresor"),
                ScrapedArtist("Maedon", ArtistRole.DJ, "Tresor"),
                ScrapedArtist("Janina", ArtistRole.DJ, "Globus"),
                ScrapedArtist("Malika", ArtistRole.DJ, "Globus"),
                ScrapedArtist("Francesco Farfa", ArtistRole.DJ, "Globus")
            )
    }

    @Test
    fun `drops the venue's unannounced-slot placeholder`() {
        // The Klubnacht bills one slot as "???" between Hypnotic Black Magic and Developer.
        events.flatMap { it.artists }.none { it.name.contains('?') } shouldBe true
    }

    @Test
    fun `drops a credit for the night's video, which the listing bills as a floor's act`() {
        // #7540: the 28.–31.12 nights list `Live Video Performance by Pixelflowers` on the Globus floor.
        actsOf("Live Video Performance by Pixelflowers", "Globus") shouldBe emptyList()
        actsOf("Floorplan", "Globus").map { it.name } shouldBe listOf("Floorplan")
    }

    @Test
    fun `drops the unnamed guest slot and keeps the seven named acts`() {
        // Event 22273 closes its line-up with `+ Special Guest` (#7701).
        val html =
            """
            <article class="event-item">
            <div class="event-date"><a href="https://tresorberlin.com/event/20270205-tresor-313-030/">Fr 05.02</a></div>
            <a class="event-title" href="https://tresorberlin.com/event/20270205-tresor-313-030/"><span><span>Tresor: 313-030</span></span></a>
            <div class="event-lineup"><div class="event-floor"><div class="floor-name">Tresor</div>
            <div class="floor-lineup">
            <div class="floor-artist"><span>Eric Cloutier</span></div>
            <div class="floor-artist"><span>Luke Hess</span></div>
            <div class="floor-artist"><span>Marsch</span></div>
            <div class="floor-artist"><span>Rebecca Goldberg</span></div>
            <div class="floor-artist"><span>Mareena b2b Z.I.P.P.O</span></div>
            <div class="floor-artist"><span>Terrence Dixon</span></div>
            <div class="floor-artist"><span>+ Special Guest</span></div></div></div></div>
            </article>
            """.trimIndent()

        scraper
            .scrape(Jsoup.parse(html, baseUrl), baseUrl)
            .single()
            .artists
            .map { it.name } shouldContainExactly
            listOf("Eric Cloutier", "Luke Hess", "Marsch", "Rebecca Goldberg", "Mareena", "Z.I.P.P.O", "Terrence Dixon")
    }

    @Test
    fun `keeps a DJ whose name ends in TBA`() {
        // Event 22278: LISA TBA hosts the night, and the venue links her SoundCloud on event 3786.
        actsOf("LISA TBA", "Tresor").map { stripArtistSuffix(it.name) } shouldBe listOf("LISA TBA")
        stripArtistSuffix("lisa tba") shouldBe "lisa tba"
    }

    @Test
    fun `reduces a branded floor label to the room it names`() {
        // The venue writes labels like "Globus x Black Rave Culture" and
        // "Tresor New Faces hosted by Grab The Groove / 23h", which would otherwise make a new
        // stage per event.
        events.flatMap { it.artists }.mapNotNull { it.stage }.distinct() shouldContainExactly
            listOf("Tresor", "Globus", "Aurora Bar")
    }

    @Test
    fun `bills an act marked live as LIVE and every other act as a DJ`() {
        val live = events.flatMap { it.artists }.filter { it.role == ArtistRole.LIVE }.map { it.name }
        // #5400: the snapshot marks these `LIVE` or `[LIVE]` after the name.
        live shouldContainExactlyInAnyOrder
            listOf(
                "KOLOAH",
                "Ngly",
                "Shackleton",
                "Nihil",
                "Arsenal Mikebe",
                "Substance",
                "dreamcastmoe",
                "BETIX",
                "Fireground",
                "Samuel Kerridge",
                "Feral",
                "Civic Instruction",
                "Kerrie",
                "INDACID"
            )
        events.flatMap { it.artists }.filterNot { it.name in live }.all { it.role == ArtistRole.DJ } shouldBe true
        // 152 billed on the floors, plus the host of the one New Faces night with no line-up (#339).
        events.sumOf { it.artists.size } shouldBe 153
        events.single { it.title == "Tresor New Faces hosted by Secret Keywords" }.artists.map { it.name } shouldBe listOf("Secret Keywords")
    }

    @Test
    fun `reads the live mark bare, bracketed and as LIVE Hybrid, and nowhere else in a name`() {
        actsOf("Marc Houle LIVE", stage = null).first().role shouldBe ArtistRole.LIVE
        actsOf("Fireground [LIVE]", stage = null).first().role shouldBe ArtistRole.LIVE
        actsOf("Colin Benders LIVE ", stage = null).first().role shouldBe ArtistRole.LIVE
        actsOf(".VRIL & Cecilia Tosh LIVE Hybrid", stage = null).first().role shouldBe ArtistRole.LIVE
        actsOf("Sarah Sommers", stage = null).first().role shouldBe ArtistRole.DJ
        actsOf("Live Rhythm Unit", stage = null).first().role shouldBe ArtistRole.DJ
        actsOf("Daniel Boubet - Live Visuals", stage = null).first().role shouldBe ArtistRole.DJ
        actsOf("Delivery", stage = null).first().role shouldBe ArtistRole.DJ
    }

    @Test
    fun `splits a back-to-back slot into both DJs`() {
        val acts = events.flatMap { it.artists }.map { it.name }
        acts shouldContain "pschukk"
        acts shouldContain "Robert We"
        acts.none { it.contains("b2b", ignoreCase = true) } shouldBe true
    }

    @Test
    fun `strips the set-format note so one DJ is one artist across nights`() {
        val acts = events.flatMap { it.artists }.map { it.name }
        acts shouldContain "Ngly"
        acts shouldContain "The Ghost"
        // The venue writes the same marker bare as well.
        acts shouldContain "Shackleton"
        acts shouldContain "dreamcastmoe"
        acts.none { it.contains('[') } shouldBe true
    }

    // Tresor x RA25 (2026-11-21) billed Appleblim twice.
    @Test
    fun `strips a bracketed set note, and keeps a bracket that names no set`() {
        actsOf("Appleblim (Grime Set)", stage = null).map { it.name } shouldBe listOf("Appleblim")
        actsOf("Set (Grime)", stage = null).map { it.name } shouldBe listOf("Set (Grime)")
    }

    @Test
    fun `drops a listening session, whose line names a release and not a performer`() {
        listOf(
            "Listening Session: Tresor.299 XOR Gate – Conic Sections",
            "Listening Session: Tresor048X Infiniti Collection ",
            "Listening Session: Oscean Collection",
            "Listening Session - Borderland (Tresor.262)",
            "Globus Listening Session: The Fear Ratio 'Slinky'"
        ).forEach { actsOf(it, stage = null).shouldBeEmpty() }
    }

    @Test
    fun `a format note after a dash leaves no dash on the stored act`() {
        // The 2026-09-19 Klubnacht's Globus slot; the dash stays here and comes off at sync.
        actsOf("Ben Sims b2b Stevie Cox - All night long", stage = null).map { stripArtistSuffix(it.name) } shouldBe listOf("Ben Sims", "Stevie Cox")
    }

    @Test
    fun `keeps an act whose name opens with a room's name`() {
        actsOf("Tresor Listening Club", stage = null).map { it.name } shouldBe listOf("Tresor Listening Club")
    }

    @Test
    fun `drops the host credit for the collective curating a floor`() {
        // "hosted by HARD WAX" is billed among the DJs but names the host, not a performer.
        events.flatMap { it.artists }.none { it.name.contains("hosted by", ignoreCase = true) } shouldBe true
    }

    @Test
    fun `never bills one act twice on the same night`() {
        events.forEach { e -> e.artists.map { it.name.lowercase() }.distinct() shouldHaveSize e.artists.size }
    }

    @Test
    fun `leaves a night without a published lineup empty rather than guessing`() {
        event("20260803-singularity").artists.shouldBeEmpty()
    }

    @Test
    fun `publishes no times, prices or images on the listing`() {
        events.all { it.startTime == null && it.pricePresale == null && it.imageUrl == null } shouldBe true
    }

    @Test
    fun `drops a programme teaser whose title spans days and which bills no one`() {
        // Event 13482: the six nights of the week are listed on their own.
        val html =
            """
            <article class="event-item">
            <div class="event-date"><a href="https://tresorberlin.com/event/20261228-tresor-new-years-week-28-12-02-01/">Mo 28.12</a></div>
            <a class="event-title" href="https://tresorberlin.com/event/20261228-tresor-new-years-week-28-12-02-01/">
            <span><span>Tresor New Year's Week 28.12 - 02.01</span></span></a>
            <div class="event-lineup"></div>
            </article>
            <article class="event-item">
            <div class="event-date"><a href="https://tresorberlin.com/event/20261229-weekender-29-12-30-12/">Di 29.12</a></div>
            <a class="event-title" href="https://tresorberlin.com/event/20261229-weekender-29-12-30-12/"><span><span>Weekender 29.12 - 30.12</span></span></a>
            <div class="event-lineup"><div class="event-floor"><div class="floor-name">Tresor</div>
            <div class="floor-lineup"><div class="floor-artist"><span>Developer</span></div></div></div></div>
            </article>
            """.trimIndent()

        scraper.scrape(Jsoup.parse(html, baseUrl), baseUrl).map { it.title } shouldBe listOf("Weekender 29.12 - 30.12")
    }

    @Test
    fun `returns no events for a page without a listing`() {
        scraper.scrape(Jsoup.parse("<html><body><main></main></body></html>", baseUrl), baseUrl).shouldBeEmpty()
    }

    @Test
    fun `credits the crew a hosted-by title names, and none where the house or its floor invites an act`() {
        // #5080: the crew is the night's promoter. The line-up bills other DJs, so the host is not an act here.
        events.single { it.title == "Tresor New Faces hosted by E2NMN" }.promoters shouldBe listOf("E2NMN")
        events.first { it.title.startsWith("Globus Invites") }.promoters shouldBe emptyList()
        events.first { it.title.startsWith("Tresor invites") }.promoters shouldBe emptyList()
    }
}
