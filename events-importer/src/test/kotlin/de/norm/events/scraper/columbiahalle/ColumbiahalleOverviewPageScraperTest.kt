package de.norm.events.scraper.columbiahalle

import de.norm.events.event.ArtistRole
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.ints.shouldBeGreaterThan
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
 * Unit tests for [ColumbiahalleOverviewPageScraper].
 *
 * Uses a real `/veranstaltungen.html` snapshot covering the variants the listing produces: a fully
 * populated concert, a show with both `AK` and `VVK` prices plus a fee note, an `ab`-qualified
 * tiered price, a sold-out sticker, a cancelled sticker, an empty price block, a co-billed title,
 * and an event four years out — which only dates correctly if the month heading is carried across
 * the stream.
 */
class ColumbiahalleOverviewPageScraperTest {
    private val scraper = ColumbiahalleOverviewPageScraper()
    private val baseUrl = "https://www.columbiahalle.berlin/veranstaltungen.html"
    private lateinit var events: List<ScrapedEvent>

    @BeforeEach
    fun setUp() {
        events = scraper.scrape(fixtureDocument("columbiahalle/columbiahalle-overview.html", baseUrl), baseUrl)
    }

    private fun event(eventId: String): ScrapedEvent = events.first { it.sourceId == "columbiahalle:$eventId" }

    @Test
    fun `extracts every event card from the fixture`() {
        events shouldHaveSize 87
    }

    @Test
    fun `assigns each event a unique sourceId`() {
        events.map { it.sourceId }.distinct() shouldHaveSize events.size
    }

    @Test
    fun `parses every field of a fully populated concert`() {
        val juju = event("9743")
        juju.title shouldBe "Juju"
        juju.subtitle shouldBe "Juju - CRASHOUT CLUBTOUR"
        juju.eventType shouldBe "CONCERT"
        // Day "07" from the card, month and year from the "August 2026" heading above it.
        juju.eventDate shouldBe LocalDate.of(2026, 8, 7)
        juju.doorsTime shouldBe LocalTime.of(18, 30)
        juju.startTime shouldBe LocalTime.of(20, 0)
        juju.pricePresale shouldBe BigDecimal("59.90")
        juju.priceBoxOffice.shouldBeNull()
        juju.priceNote.shouldBeNull()
        juju.status shouldBe "SCHEDULED"
        juju.soldOut shouldBe false
        juju.sourceUrl shouldBe "https://www.columbiahalle.berlin/veranstaltungen.html#event_9743"
        juju.ticketUrl shouldBe "https://store.juju44.net/products/album-2026-releaseshow-berlin-stehplatz-bundle"
        juju.promoters shouldContainExactly listOf("Boldt Berlin Konzertagentur GmbH")
        juju.description.shouldNotBeNull() shouldStartWith "Juju ist eine der prägendsten Stimmen im Deutschrap"
        // Each paragraph of the description is a line of its own (#4778).
        juju.description
            .shouldNotBeNull()
            .lines()
            .size shouldBeGreaterThan 1
        juju.artists shouldContainExactly listOf(ScrapedArtist("Juju", ArtistRole.HEADLINER, titleDerived = true))
    }

    @Test
    fun `resolves the site-relative poster path against the listing URL`() {
        event("9743").imageUrl shouldBe
            "https://www.columbiahalle.berlin/files/BilderCache/img_event_9743_files260324juju20angepisst2020" +
            "freestylefinalskorn260324juju20angepisst2020freestylefinalsimg3364c2a9woodywoodsnc2a9woodywoodsnjpg_640.jpg"
    }

    @Test
    fun `splits AK and VVK into box-office and presale, keeping the fee note`() {
        val deathCab = event("9728")
        deathCab.eventDate shouldBe LocalDate.of(2026, 10, 1)
        deathCab.priceBoxOffice shouldBe BigDecimal("48.00")
        deathCab.pricePresale shouldBe BigDecimal("38.00")
        deathCab.priceNote shouldBe "AK: 48,00 € VVK: 38,00 € zzgl. Gebühr"
    }

    @Test
    fun `keeps the raw text as a note when the price is only a from-price`() {
        val sido = event("8494")
        sido.pricePresale shouldBe BigDecimal("74.99")
        sido.priceNote shouldBe "VVK: ab 74,99 €"
    }

    @Test
    fun `extracts the support act from a Support subtitle`() {
        event("9728").artists shouldContainExactly
            listOf(
                ScrapedArtist("Death Cab For Cutie", ArtistRole.HEADLINER, titleDerived = true),
                ScrapedArtist("Pool Kids", ArtistRole.SUPPORT)
            )
    }

    @Test
    fun `bills the support line in a second h3, and keeps the tour name as the subtitle`() {
        // Kitschkrieg: "KITSCHKRIEG LIVE" then "Support: 255 & BLUMENGARTEN" (#1953).
        val kitschkrieg = event("9759")
        kitschkrieg.subtitle shouldBe "KITSCHKRIEG LIVE"
        kitschkrieg.artists.filter { it.role == ArtistRole.SUPPORT }.map { it.name } shouldContainExactly listOf("255", "BLUMENGARTEN")
        event("9715").artists.filter { it.role == ArtistRole.SUPPORT }.map { it.name } shouldContainExactly listOf("Those Damn Crows")
    }

    private val teaserEvents by lazy {
        scraper.scrape(
            fixtureDocument("columbiahalle/columbiahalle-overview-teaser.html", baseUrl),
            baseUrl
        )
    }

    @Test
    fun `reads a bare comma list under a title as the bill, and does not mint the title`() {
        val unity = teaserEvents.first { it.sourceId == "columbiahalle:9711" }
        unity.title shouldBe "Unity"
        unity.artists.map { it.name } shouldBe listOf("VNV Nation", "IAMX", "Northern Lite", "Zeromancer")
    }

    @Test
    fun `bills a support line in the teaser, and ignores a notice or a credit there`() {
        teaserEvents.first { it.title == "Betontod" }.artists.map { it.name to it.role } shouldBe
            listOf("Betontod" to ArtistRole.HEADLINER, "Rogers" to ArtistRole.SUPPORT)
        // The h3 and the teaser both name Rose Gray; she is billed once.
        teaserEvents.first { it.title == "Tove Lo" }.artists.map { it.name.lowercase() } shouldBe listOf("tove lo", "rose gray")
        teaserEvents.first { it.title == "OG Keemo" }.artists.map { it.name } shouldBe listOf("OG Keemo")
    }

    @Test
    fun `splits a co-billed title into one headliner per act`() {
        val metric = event("9729")
        metric.title shouldBe "METRIC / BROKEN SOCIAL SCENE / STARS"
        metric.artists shouldContainExactly
            listOf(
                ScrapedArtist("METRIC", ArtistRole.HEADLINER, titleDerived = true),
                ScrapedArtist("BROKEN SOCIAL SCENE", ArtistRole.HEADLINER, titleDerived = true),
                ScrapedArtist("STARS", ArtistRole.HEADLINER, titleDerived = true)
            )
    }

    @Test
    fun `mints no artist for a series billed under its own name`() {
        val kban = event("9720")
        kban.title shouldBe "KEIN BOCK AUF NAZIS"
        kban.eventType shouldBe "CONCERT"
        kban.artists.shouldBeEmpty()
    }

    @Test
    fun `flags a sold-out show from its sticker without changing status`() {
        val sido = event("8494")
        sido.soldOut shouldBe true
        sido.status shouldBe "SCHEDULED"
        sido.eventDate shouldBe LocalDate.of(2026, 12, 15)
    }

    @Test
    fun `reads a cancelled show from its sticker`() {
        val unity = event("9711")
        unity.title shouldBe "Unity"
        unity.status shouldBe "CANCELLED"
        unity.soldOut shouldBe false
        unity.eventDate shouldBe LocalDate.of(2026, 10, 2)
    }

    @Test
    fun `leaves all prices null when the price block is empty`() {
        val editors = event("9767")
        editors.pricePresale.shouldBeNull()
        editors.priceBoxOffice.shouldBeNull()
        editors.priceNote.shouldBeNull()
        editors.free shouldBe false
        editors.subtitle.shouldBeNull()
        editors.soldOut shouldBe true
    }

    @Test
    fun `carries the month heading across year boundaries to the far-future event`() {
        val tzk = event("9687")
        tzk.title shouldBe "TZK"
        tzk.eventDate shouldBe LocalDate.of(2030, 12, 28)
        tzk.promoters shouldContainExactly listOf("Loft Concerts")
    }

    @Test
    fun `imports the whole listing in chronological order`() {
        events.map { it.eventDate } shouldBe events.map { it.eventDate }.sorted()
    }

    @Test
    fun `types a show whose blurb names its comedians COMEDY, and bills the comedians of its Live mit line`() {
        // The Bratwurst & Baklava card from the live listing on 2026-10-23 (#3767).
        val show = scraper.scrape(fixtureDocument("columbiahalle/columbiahalle-overview-comedy.html", baseUrl), baseUrl).single()

        show.title shouldBe "Bratwurst & Baklava"
        show.eventType shouldBe "COMEDY"
        show.eventDate shouldBe LocalDate.of(2026, 11, 4)
        show.artists shouldContainExactly
            listOf(
                ScrapedArtist("Bastian Bielendorfer", ArtistRole.HEADLINER, titleDerived = true),
                ScrapedArtist("Özcan Cosar", ArtistRole.HEADLINER, titleDerived = true)
            )
    }

    @Test
    fun `keeps billing the comedians a comedy card names in its title`() {
        // The same show in the earlier layout: the comedians in the h2, the format in the h3.
        val show = event("9744")
        show.eventType shouldBe "COMEDY"
        show.artists.map { it.name } shouldContainExactly listOf("Bastian Bielendorfer", "Özcan Cosar")
        events.filter { it.eventType == "COMEDY" }.map { it.sourceId } shouldContainExactly listOf("columbiahalle:9744")
    }

    @Test
    fun `skips a boxing night and keeps the concerts beside it`() {
        // The first three October 2027 cards from the live listing on 2026-12-08 (#6179).
        val kept = scraper.scrape(fixtureDocument("columbiahalle/columbiahalle-overview-boxing.html", baseUrl), baseUrl)

        kept.map { it.title } shouldContainExactly listOf("Kruder & Dorfmeister", "Frank Turner & The Sleeping Souls")
        // Event 17224: a duo, not two acts.
        kept.first { it.sourceId == "columbiahalle:9813" }.artists.map { it.name } shouldContainExactly listOf("Kruder & Dorfmeister")
    }

    @Test
    fun `stores the destination a relocation sticker names`() {
        // The Betontod card from the live listing on 2026-09-30.
        val betontod = scraper.scrape(fixtureDocument("columbiahalle/columbiahalle-overview-relocated.html", baseUrl), baseUrl).single()
        val stored = betontod.toEventEntity(venueId = 1L, venueSlug = "columbiahalle", eventSourceId = 1L)

        stored.status shouldBe "RELOCATED"
        stored.relocatedTo shouldBe "huxleys"
    }

    @Test
    fun `a notice in the teaser cancels its night and not the twin it moves the tickets to`() {
        // The page saved 2026-10-06: Bleachers' second night says "nicht stattfinden wird" in its teaser, and the
        // sticker only "Zusammengelegt mit dem 09.11." (#5084).
        val nights = scraper.scrape(fixtureDocument("columbiahalle/columbiahalle-overview-de-pair.html", baseUrl), baseUrl)

        nights.single { it.sourceId == "columbiahalle:9740" }.status shouldBe "CANCELLED"
        nights.single { it.sourceId == "columbiahalle:9739" }.status shouldBe "SCHEDULED"
    }

    private fun billOf(title: String): List<String> {
        val html =
            """
            <div class="mod_eventlist"><div class="eventlist_monat">März 2027</div>
              <div class="eventlist_event"><div class="event_inhalt" id="event_9799"><div class="event_datum_tag">06</div><h2>$title</h2></div></div>
            </div>
            """.trimIndent()
        return scraper
            .scrape(Jsoup.parse(html, baseUrl), baseUrl)
            .single()
            .artists
            .map { it.name }
    }

    @Test
    fun `bills the acts a title lists after its quoted motto (event 15371)`() {
        billOf(
            "Electric Kingdom! „ORIGINAL PLAYERS“ - Westbam - Mr X &amp; Mr Y - Lexy &amp; K-Paul - DJ I.C.O.N. - Chemical Reaction Food und vielen mehr!"
        ) shouldContainExactly
            listOf("Westbam", "Mr X & Mr Y", "Lexy & K-Paul", "DJ I.C.O.N.", "Chemical Reaction Food")
    }

    @Test
    fun `reads no list from a quoted title with a tour name`() {
        billOf("Juju „Crashout“ - Clubtour").size shouldBe 1
    }
}
