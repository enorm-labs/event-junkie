package de.norm.events.scraper.tresor

import de.norm.events.event.ArtistRole
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.fixtureDocument
import de.norm.events.scraper.fixtureText
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotContain
import io.kotest.matchers.string.shouldStartWith
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime

/**
 * The event page exists to supply the two fields the listing lacks — a start time derived from the
 * night's opening set, and a blurb that must be cut off before the venue's standing policy text.
 */
class TresorDetailPageScraperTest {
    private val scraper = TresorDetailPageScraper()

    private fun scrape(
        fixture: String,
        slug: String
    ): ScrapedEvent? {
        val url = "https://tresorberlin.com/event/$slug/"
        return scraper.scrape(fixtureDocument("tresor/$fixture", url), url)
    }

    @Test
    fun `derives the start time from the night's opening set`() {
        val klubnacht = scrape("tresor-detail-klubnacht.html", "20260801-tresor-klubnacht")
        klubnacht.shouldNotBeNull()
        // The first floor's first slot reads "23:00-02:00"; the venue publishes no doors or start time.
        klubnacht.startTime shouldBe LocalTime.of(23, 0)
        klubnacht.eventDate shouldBe LocalDate.of(2026, 8, 1)
        klubnacht.sourceId shouldBe "tresor:20260801-tresor-klubnacht"
    }

    @Test
    fun `starts with the floor that opens first, not the first floor on the page`() {
        // New Year's Eve 2026: Globus opened an hour before the Tresor floor, and OHM the morning after.
        startTimeOf("22:00-01:00", "21:00-00:30", "00:30-04:30", "10:00-12:00") shouldBe LocalTime.of(21, 0)
        startTimeOf("23:00-02:00", "00:00-03:00") shouldBe LocalTime.of(23, 0)
        startTimeOf("23:00-02:00", "???") shouldBe LocalTime.of(23, 0)
        startTimeOf("???", "23:30-02:00").shouldBeNull()
    }

    /** The start time of a night whose floors open with [openings], in page order. */
    private fun startTimeOf(vararg openings: String): LocalTime? {
        val url = "https://tresorberlin.com/event/20261231-night/"
        val floors =
            openings.joinToString("") {
                """<div class="floor"><div class="floor-name">Floor</div><a class="lineup-item"><div class="lineup-time">$it</div>""" +
                    """<div class="lineup-name">Act</div></a></div>"""
            }
        val html =
            """<html><head><title>Night | Tresor Berlin</title></head><body class="single-event"><main class="main-content">$floors</main></body></html>"""
        return scraper.scrape(Jsoup.parse(html, url), url).shouldNotBeNull().startTime
    }

    @Test
    fun `reads the poster at the size og-image names, falling back to the page's own image`() {
        scrape("tresor-detail-klubnacht.html", "20260801-tresor-klubnacht").shouldNotBeNull().imageUrl shouldBe
            "https://tresorberlin.com/wp-content/uploads/2026/06/aspiration-180x140-oil-on-canvas-2024-ch-e1782818421888-1536x1536.jpg"

        val url = "https://tresorberlin.com/event/20260801-tresor-klubnacht/"
        val withoutOpenGraph =
            fixtureText("tresor/tresor-detail-klubnacht.html")
                .replace("og:image", "og:removed")
        scraper.scrape(Jsoup.parse(withoutOpenGraph, url), url).shouldNotBeNull().imageUrl shouldBe
            "https://tresorberlin.com/wp-content/uploads/2026/06/aspiration-180x140-oil-on-canvas-2024-ch-e1782818421888-2880x2882.jpg"
    }

    @Test
    fun `drops a listening session, which plays a record and bills no performer`() {
        // "Globus Listening Session: The Fear Ratio 'Slinky'" opens the Globus floor.
        val night = scrape("tresor-detail-globus-session.html", "20260905-tresor-invites-o-v-r")
        night.shouldNotBeNull()

        night.artists.filter { it.stage == "Globus" }.map { it.name } shouldBe listOf("Stella Zekri", "CRYME")
        night.artists.map { it.name } shouldContain "Samuel Kerridge"
    }

    @Test
    fun `drops a credit for the night's video, and keeps the DJs`() {
        // #7540: the Globus floor bills `Live Video Performance by Pixelflowers` beside the DJs, with no time.
        val night = scrape("tresor-detail-video-credit.html", "20261228-tresor-invites-floorplan-x-fjaak")
        night.shouldNotBeNull()

        night.artists.map { it.name } shouldContainExactlyInAnyOrder
            listOf("Morgenstern", "Augusto Taito", "Shaleen", "DJ Westfa", "Floorplan", "FJAAK")
    }

    @Test
    fun `bills an act live when its subtitle or its name marks it live, and only then`() {
        // #5400: the event page marks Sue Léwig `LIVE` in `.lineup-subtitle` alone; Lady Starlight carries it in the name too.
        val url = "https://tresorberlin.com/event/20261123-singularity/"
        val html =
            """
            <html><head><title>Singularity | Tresor Berlin</title></head><body class="single-event"><main class="main-content"><div class="floor"><div class="floor-name">Tresor</div>
            <a class="lineup-item"><div class="lineup-time">23:00-01:00</div><div class="lineup-name">Sue Léwig</div>
            <div class="lineup-subtitle small">LIVE</div></a>
            <a class="lineup-item"><div class="lineup-time">01:00-02:00</div><div class="lineup-name">.VRIL &amp; Cecilia Tosh</div>
            <div class="lineup-subtitle small">LIVE Hybrid</div></a>
            <a class="lineup-item"><div class="lineup-time">02:00-03:00</div><div class="lineup-name">Lady Starlight LIVE</div>
            <div class="lineup-subtitle small">LIVE</div></a>
            <a class="lineup-item"><div class="lineup-time">03:00-04:00</div><div class="lineup-name">Daniel Boubet</div>
            <div class="lineup-subtitle small">Live Visuals</div></a>
            <a class="lineup-item"><div class="lineup-time">04:00-END</div><div class="lineup-name">Sarah Sommers</div></a>
            </div></main></body></html>
            """.trimIndent()

        scraper
            .scrape(Jsoup.parse(html, url), url)
            .shouldNotBeNull()
            .artists
            .map { it.name to it.role } shouldBe
            listOf(
                "Sue Léwig" to ArtistRole.LIVE,
                ".VRIL & Cecilia Tosh" to ArtistRole.LIVE,
                "Lady Starlight" to ArtistRole.LIVE,
                "Daniel Boubet" to ArtistRole.DJ,
                "Sarah Sommers" to ArtistRole.DJ
            )
    }

    @Test
    fun `keeps an act whose subtitle names live visuals a DJ`() {
        val aquabahn = scrape("tresor-detail-blurb.html", "20260807-tresor-aquabahn-x-mechatronica").shouldNotBeNull()
        aquabahn.artists.single { it.name.startsWith("Daniel Boubet") }.role shouldBe ArtistRole.DJ
    }

    @Test
    fun `keeps the blurb and cuts the standing policy text`() {
        val klubnacht = scrape("tresor-detail-klubnacht.html", "20260801-tresor-klubnacht")
        klubnacht.shouldNotBeNull()
        klubnacht.description.shouldNotBeNull() shouldStartWith "Due to personal reasons"
        // Everything below the underscore rule is repeated verbatim on every night.
        klubnacht.description.shouldNotBeNull() shouldNotContain "Guest Information"
        klubnacht.description.shouldNotBeNull() shouldNotContain "self-service lockers"
    }

    // #5972: most pages carry no underscore rule; the policy then starts at its own heading.
    @Test
    fun `cuts the policy at its heading when a page has no underscore rule`() {
        val playhaus = scrape("tresor-detail-no-rule.html", "20261209-tresor-new-faces-hosted-by-playhaus").shouldNotBeNull()
        playhaus.description.shouldNotBeNull() shouldStartWith "Tresor New Faces hosted by Playhaus\nPlayhaus is a quality-driven project"
        playhaus.description.shouldNotBeNull() shouldNotContain "Ticket Policy"
        playhaus.description.shouldNotBeNull() shouldNotContain "Guest Information"
        playhaus.description.shouldNotBeNull() shouldNotContain "lockers"
    }

    // Event 16316: the page holds only the standing policy, so the night has no description of its own.
    @Test
    fun `stores no description when a page has only the policy`() {
        scrape("tresor-detail-policy-only.html", "20270106-tresor-new-faces-hosted-by-tresor").shouldNotBeNull().description.shouldBeNull()
    }

    @Test
    fun `still reads the RA ticket link from the policy it cuts`() {
        scrape("tresor-detail-policy-only.html", "20270106-tresor-new-faces-hosted-by-tresor").shouldNotBeNull().ticketUrl shouldBe
            "https://ra.co/events/2597847"
    }

    @Test
    fun `reads a genuine event blurb`() {
        val aquabahn = scrape("tresor-detail-blurb.html", "20260807-tresor-aquabahn-x-mechatronica")
        aquabahn.shouldNotBeNull()
        aquabahn.description.shouldNotBeNull() shouldStartWith "Aquabahn"
        aquabahn.startTime shouldBe LocalTime.of(23, 0)
    }

    @Test
    fun `leaves the start time null when the page publishes no set times`() {
        val singularity = scrape("tresor-detail-no-times.html", "20260803-singularity")
        singularity.shouldNotBeNull()
        singularity.startTime.shouldBeNull()
        singularity.eventDate shouldBe LocalDate.of(2026, 8, 3)
    }

    @Test
    fun `ignores the whole programme the page repeats in its footer`() {
        // Every event page lists all 30 upcoming nights below its own section, in the same markup
        // the listing uses — an unscoped read filed the entire month's lineup under one night.
        val event = scrape("tresor-detail-no-times.html", "20260803-singularity")
        event.shouldNotBeNull()
        event.artists shouldBe emptyList()
    }

    @Test
    fun `returns null for a page without a title`() {
        val url = "https://tresorberlin.com/event/20260801-x/"
        scraper.scrape(Jsoup.parse("<html><head></head><body></body></html>", url), url).shouldBeNull()
    }

    @Test
    fun `gives each act its slot's start and end, across midnight and per floor`() {
        val klubnacht = scrape("tresor-detail-klubnacht.html", "20260801-tresor-klubnacht").shouldNotBeNull()
        val sets = klubnacht.artists.associate { it.name to (it.setStart to it.setEnd) }

        // "23:00-02:00" on Saturday 1 August runs into Sunday.
        sets.getValue("Hypnotic Black Magic") shouldBe (Instant.parse("2026-08-01T21:00:00Z") to Instant.parse("2026-08-02T00:00:00Z"))
        // After the unannounced "???" slot, "04:30 – 07:30" is Sunday morning, en dash and all.
        sets.getValue("Developer") shouldBe (Instant.parse("2026-08-02T02:30:00Z") to Instant.parse("2026-08-02T05:30:00Z"))
        // "07:30-END" has a start and no end.
        sets.getValue("Maedon") shouldBe (Instant.parse("2026-08-02T05:30:00Z") to null)
        // The Globus floor opens at "00:00", which is already Sunday.
        sets.getValue("Janina") shouldBe (Instant.parse("2026-08-01T22:00:00Z") to Instant.parse("2026-08-02T00:30:00Z"))
    }

    @Test
    fun `leaves an act without a slot time untimed`() {
        val night = scrape("tresor-detail-blurb.html", "20260807-tresor-aquabahn-x-mechatronica").shouldNotBeNull()

        night.artists
            .first { it.name.startsWith("Daniel Boubet") }
            .setStart
            .shouldBeNull()
        night.artists.first { it.name == "Aura Nox" }.setStart shouldBe Instant.parse("2026-08-07T21:00:00Z")
    }

    @Test
    fun `rejects the home page a dead event link redirects to`() {
        // Tresor answers every event URL with a 302 to its home page (#2000); the listing's data must stand.
        scrape("tresor-home.html", "20261010-tresor-klubnacht").shouldBeNull()
    }

    @Test
    fun `reads the ticket link to the night's Resident Advisor event from the policy text (#5106)`() {
        scrape("tresor-detail-blurb.html", "20260807-tresor-aquabahn-x-mechatronica").shouldNotBeNull().ticketUrl shouldBe
            "https://ra.co/events/2479447"
        scrape("tresor-detail-globus-session.html", "20260905-tresor-invites-o-v-r").shouldNotBeNull().ticketUrl shouldBe
            "https://ra.co/events/2499789"
        scrape("tresor-detail-klubnacht.html", "20260801-tresor-klubnacht").shouldNotBeNull().ticketUrl shouldBe
            "https://ra.co/events/2479377"
    }

    @Test
    fun `stores no ticket link for a placeholder or the club's generic Resident Advisor page`() {
        val url = "https://tresorberlin.com/event/20260801-x/"

        fun page(links: String) =
            Jsoup.parse(
                """
                <html><head><title>Night | Tresor</title></head><body class="single-event">
                <main class="main-content"><div class="main-text">Blurb<br>_____<p>$links</p></div></main>
                </body></html>
                """.trimIndent(),
                url
            )

        val placeholder = """<a href="https://ra.co/events/XXXXX">Tickets via RA</a> <a href="https://ra.co/clubs/5494">RA</a>"""
        scraper
            .scrape(page(placeholder), url)
            .shouldNotBeNull()
            .ticketUrl
            .shouldBeNull()
        scraper
            .scrape(page("""<a href="https://ra.co/clubs/5494">RA</a>"""), url)
            .shouldNotBeNull()
            .ticketUrl
            .shouldBeNull()
    }
}
