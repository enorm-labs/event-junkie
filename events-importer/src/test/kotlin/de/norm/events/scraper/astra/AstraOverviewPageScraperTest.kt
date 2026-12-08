package de.norm.events.scraper.astra

import de.norm.events.event.ArtistRole
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.UNRESOLVED_EVENT_DATE
import de.norm.events.scraper.fixtureDocument
import de.norm.events.scraper.splitSubtitleNotice
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import org.jsoup.Jsoup
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.time.LocalDate

/**
 * Unit tests for [AstraOverviewPageScraper].
 *
 * Uses a static HTML fixture with a representative mix of articles: a dateless
 * festival teaser, a plain concert, an empty-kind concert with support acts,
 * a sold-out event, a three-day festival whose last day Astra mislabeled
 * as a concert, and three tour or fest nights that bill their line-up in the subtitle.
 */
class AstraOverviewPageScraperTest {
    private val scraper = AstraOverviewPageScraper()
    private val baseUrl = "https://www.astra-berlin.de/"
    private lateinit var events: List<ScrapedEvent>

    @BeforeEach
    fun setUp() {
        events = scraper.scrape(fixtureDocument("astra/astra-overview.html", baseUrl), baseUrl)
    }

    private fun event(titleFragment: String): ScrapedEvent = events.first { it.title.contains(titleFragment, ignoreCase = true) }

    @Test
    fun `extracts all articles from the fixture`() {
        events shouldHaveSize 10
    }

    @Test
    fun `drops a market, which EVENT_SCOPE keeps out (event 17164)`() {
        val html =
            """
            <article class="event" data-realdate="2026-12-12 12:00:00 +0100">
              <div class="event__date event__date--full">12.12.26</div>
              <div class="event__middle-col">
                <h1 class="event__title"><a class="event__title-link" href="/events/2026-12-12-the-big-queer-market">THE BIG QUEER MARKET</a></h1>
                <div class="event__subtitle">CHRISTMAS EDITION BERLIN</div>
              </div>
            </article>
            """.trimIndent()

        scraper.scrape(Jsoup.parse(html, baseUrl), baseUrl).shouldBeEmpty()
    }

    @Test
    fun `parses date, type and resolves the detail URL for a concert`() {
        val angus = event("Angus")
        angus.eventType shouldBe "CONCERT"
        angus.eventDate shouldBe LocalDate.of(2026, 7, 8)
        angus.sourceUrl shouldBe "https://www.astra-berlin.de/events/2026-07-08-angus---julia-stone"
        angus.sourceId shouldBe "astra:2026-07-08-angus---julia-stone"
    }

    @Test
    fun `adds the headliner for a confirmed concert even without support acts`() {
        event("Angus").artists shouldContainExactly listOf(ScrapedArtist("ANGUS & JULIA STONE", ArtistRole.HEADLINER, titleDerived = true))
    }

    @Test
    fun `extracts headliner and support acts from the subtitle, excluding a note appended after the support line`() {
        // Green Lung has no kind label, but the "Support:" line confirms the title
        // is the headliner. Its subtitle appends a rescheduling note on a later <br>
        // line — only the "Support:" line must feed artist extraction, so the note
        // must not be absorbed into the last support act ("GNOME").
        event("Green Lung").artists shouldContainExactly
            listOf(
                ScrapedArtist("GREEN LUNG", ArtistRole.HEADLINER, titleDerived = true),
                ScrapedArtist("HIGH ON FIRE", ArtistRole.SUPPORT),
                ScrapedArtist("GNOME", ArtistRole.SUPPORT)
            )
    }

    @Test
    fun `stores a notice appended below the subtitle as the description, not as subtitle text`() {
        val greenLung = event("Green Lung")
        greenLung.subtitle shouldBe "„Dance To The Grave Tour MMXXVI - 2026\" + Support: HIGH ON FIRE & GNOME"
        greenLung.description shouldBe "NEUER TERMIN! BEREITS GEKAUFTE TICKETS BEHALTEN IHRE GÜLTIGKEIT."
    }

    @Test
    fun `keeps a festival's lower-case lineup after a blank line in the subtitle`() {
        // Only a shouted line after the blank is a notice; a lineup list is subtitle text.
        splitSubtitleNotice(listOf("Every Voice Feeds The Chorus", "", "Mit Homefront, Touché Amoré & Greet Death!")) shouldBe
            ("Every Voice Feeds The Chorus Mit Homefront, Touché Amoré & Greet Death!" to null)
        splitSubtitleNotice(listOf("„Tour ins Blaue 2026\"", "", "DAS KONZERT IST RESTLOS AUSVERKAUFT!")) shouldBe
            ("„Tour ins Blaue 2026\"" to "DAS KONZERT IST RESTLOS AUSVERKAUFT!")
        splitSubtitleNotice(emptyList()) shouldBe (null to null)
    }

    @Test
    fun `does not extract artists for a festival`() {
        val festival = event("Berlin Breakout")
        festival.eventType shouldBe "FESTIVAL"
        festival.artists.shouldBeEmpty()
    }

    @Test
    fun `uses the unresolved-date sentinel for the dateless teaser`() {
        // The featured teaser has no date in its markup; the detail page fills it in later.
        event("Berlin Breakout").eventDate shouldBe UNRESOLVED_EVENT_DATE
    }

    @Test
    fun `corrects a festival day that Astra mislabeled as a concert`() {
        // The three "OUT OF LINE WEEKENDER 2027" days share one title; Astra tags
        // Day 1/2 as Festival but Day 3 as Concert. Day 3 should be corrected to
        // FESTIVAL via its festival siblings, and its title-as-headliner dropped.
        val days = events.filter { it.title == "OUT OF LINE WEEKENDER 2027" }
        days shouldHaveSize 3
        days.map { it.eventType }.toSet() shouldBe setOf("FESTIVAL")
        days.forEach { it.artists.shouldBeEmpty() }
    }

    @Test
    fun `bills a tour's feat line-up when the title names no act`() {
        event("Revival Tour").artists shouldContainExactly
            listOf(
                ScrapedArtist("FRANK TURNER", ArtistRole.HEADLINER),
                ScrapedArtist("CHUCK RAGAN", ArtistRole.SUPPORT),
                ScrapedArtist("TIM BARRY", ArtistRole.SUPPORT),
                ScrapedArtist("BEN NICHOLS", ArtistRole.SUPPORT)
            )
    }

    @Test
    fun `bills a fest's Live line-up when the title names no act`() {
        event("Grobes Fest").artists shouldContainExactly
            listOf(
                ScrapedArtist("SLIME", ArtistRole.HEADLINER),
                ScrapedArtist("FOCUS.", ArtistRole.SUPPORT),
                ScrapedArtist("RANTANPLAN", ArtistRole.SUPPORT),
                ScrapedArtist("KNOCHENFABRIK", ArtistRole.SUPPORT)
            )
    }

    @Test
    fun `keeps the title act when a feat line bills its guests`() {
        // Event 14573 lost Underøath to its two guests.
        artistsOf("Underøath", listOf("Europe / UK Tour 2027", "feat. Saosin and I Promised the World"), "CONCERT")
            .map { it.name to it.role } shouldContainExactly
            listOf("Underøath" to ArtistRole.HEADLINER, "Saosin" to ArtistRole.SUPPORT, "I Promised the World" to ArtistRole.SUPPORT)
    }

    @Test
    fun `bills no package title as an act when its Live line names the bill`() {
        event("Monsters Of Punk").artists.map { it.name to it.role } shouldContainExactly
            listOf(
                "THE EXPLOITED" to ArtistRole.HEADLINER,
                "DISCHARGE" to ArtistRole.SUPPORT,
                "CONFLICT" to ArtistRole.SUPPORT,
                "VARUKERS" to ArtistRole.SUPPORT,
                "HASS" to ArtistRole.SUPPORT,
                "DEZERTER" to ArtistRole.SUPPORT,
                "SHELL SHOCKED" to ArtistRole.SUPPORT,
                "MANEGE FREI" to ArtistRole.SUPPORT
            )
    }

    @Test
    fun `keeps the title's act as headliner over a one-act feat line`() {
        artistsOf("FRANK TURNER", listOf("feat. Chuck Ragan", "+ Support: Tim Barry"), "CONCERT") shouldContainExactly
            listOf(
                ScrapedArtist("FRANK TURNER", ArtistRole.HEADLINER, titleDerived = true),
                ScrapedArtist("Chuck Ragan", ArtistRole.SUPPORT),
                ScrapedArtist("Tim Barry", ArtistRole.SUPPORT)
            )
    }

    @Test
    fun `keeps a co-billed title act the Live line names and drops the one it does not`() {
        artistsOf("PUNK NIGHT + SLIME", listOf("Live: Slime, Rantanplan"), "CONCERT") shouldContainExactly
            listOf(
                ScrapedArtist("SLIME", ArtistRole.HEADLINER, titleDerived = true),
                ScrapedArtist("Rantanplan", ArtistRole.SUPPORT)
            )
    }

    @Test
    fun `does not bill a title's act twice when the Live line repeats it`() {
        artistsOf("SLIME", listOf("Live: Slime + Rantanplan", "+ Support: Focus."), "CONCERT") shouldContainExactly
            listOf(
                ScrapedArtist("SLIME", ArtistRole.HEADLINER, titleDerived = true),
                ScrapedArtist("Rantanplan", ArtistRole.SUPPORT),
                ScrapedArtist("Focus.", ArtistRole.SUPPORT)
            )
    }

    @Test
    fun `bills no unnamed very special guests as the support`() {
        // Event 243 (#5668).
        artistsOf("Toxpack", listOf("+ Support: Very Special Guests"), "CONCERT") shouldContainExactly
            listOf(ScrapedArtist("Toxpack", ArtistRole.HEADLINER, titleDerived = true))
    }

    @Test
    fun `reads no line-up from a line without the marker, a Live without its colon, or a non-concert`() {
        subtitleLineup(listOf("Live in Berlin", "„Support Real Artists Tour '26\"", "+ Q&A w/ El Hefe")).shouldBeEmpty()
        subtitleLineup(listOf("featuring Kate NV", "LIVE: A, B")) shouldContainExactly listOf("Kate NV", "A", "B")
        artistsOf("GROBES FEST 2026", listOf("Live: SLIME + FOCUS."), "FESTIVAL").shouldBeEmpty()
    }

    @Test
    fun `bills no act for a tribute show production that names no performer`() {
        // Event 13385 (#4835).
        artistsOf("K-Pop Showdown – The Ultimate Tribute Show", emptyList(), "CONCERT").shouldBeEmpty()
        artistsOf("NIRVANA TRIBUTE", emptyList(), "CONCERT").map { it.name } shouldContainExactly listOf("NIRVANA TRIBUTE")
    }

    @Test
    fun `flags a sold-out event`() {
        val chapo = event("Chapo")
        chapo.soldOut shouldBe true
        chapo.status shouldBe "SCHEDULED"
    }

    @Test
    fun `takes a subtitle made only of a sold-out banner as the description`() {
        val lilPeep = scraper.scrape(fixtureDocument("astra/astra-overview-notice-only-subtitle.html", baseUrl), baseUrl).single()

        lilPeep.subtitle shouldBe null
        lilPeep.description shouldBe "DIE SHOW IST RESTLOS AUSVERKAUFT UND ES WIRD KEINE TICKETS AN DER ABENDKASSE GEBEN!"
        lilPeep.soldOut shouldBe true
    }
}
