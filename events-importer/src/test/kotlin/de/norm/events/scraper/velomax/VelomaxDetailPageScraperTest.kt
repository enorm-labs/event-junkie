package de.norm.events.scraper.velomax

import de.norm.events.event.ArtistRole
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.kotest.matchers.string.shouldStartWith
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.LocalTime

/**
 * Unit tests for [VelomaxDetailPageScraper].
 *
 * Uses real detail-page snapshots from two of the three hall domains. The point of these tests is
 * that everything comes from the page's schema.org Microdata rather than its rendered markup — and
 * that it stays scoped to the single-event block, since each page also renders a teaser strip
 * carrying *other* events' dates, titles and images.
 */
class VelomaxDetailPageScraperTest {
    private val scraper = VelomaxDetailPageScraper()

    private fun scrape(
        fixture: String,
        sourceUrl: String,
        hall: VelomaxHall
    ): ScrapedEvent? = scraper.scrape(fixtureDocument("velomax/$fixture", sourceUrl), sourceUrl, hall)

    @Test
    fun `reads every field from the schema-org Microdata`() {
        val joji =
            scrape(
                "velomax-detail-concert.html",
                "https://www.velodrom.de/events/event/joji-velodrom-2026-08-29",
                VelomaxHall.VELODROM
            )
        joji.shouldNotBeNull()
        joji.title shouldBe "Joji"
        // The `<br>` splits the block: the tour name is the subtitle, the line below it a billing (#1680).
        joji.subtitle shouldBe "SOLARIS"
        joji.artists.map { it.name to it.role } shouldContainExactly listOf("Joji" to ArtistRole.HEADLINER, "Tommy Richmann" to ArtistRole.SUPPORT)
        // startDate / doorTime carry machine-readable `datetime` attributes; the rendered text is
        // only "20:00 Uhr", with no date at all.
        joji.eventDate shouldBe LocalDate.of(2026, 8, 29)
        joji.startTime shouldBe LocalTime.of(20, 0)
        joji.doorsTime shouldBe LocalTime.of(18, 0)
        joji.status shouldBe "SCHEDULED"
        joji.sourceId shouldBe "velodrom:joji-velodrom-2026-08-29"
        joji.promoters shouldContainExactly listOf("Live Nation GmbH")
        joji.description.shouldNotBeNull() shouldStartWith "Der gefeierte Sänger und Produzent Joji"
        joji.description.shouldNotBeNull() shouldNotContain "Joji - Last of a dying breed"
        joji.ticketUrl.shouldNotBeNull() shouldStartWith "https://www.eventim.de/"
        joji.imageUrl.shouldNotBeNull() shouldStartWith "https://www.velodrom.de/fileadmin/"
    }

    @Test
    fun `does not take the teaser strip's data for the event's own`() {
        // The page's "Wir empfehlen" strip leads with Evanescence on 25 September; reading the page
        // unscoped would take that date, title or image.
        val joji =
            scrape(
                "velomax-detail-concert.html",
                "https://www.velodrom.de/events/event/joji-velodrom-2026-08-29",
                VelomaxHall.VELODROM
            )
        joji.shouldNotBeNull()
        joji.title shouldBe "Joji"
        joji.eventDate shouldBe LocalDate.of(2026, 8, 29)
        joji.imageUrl.shouldNotBeNull().contains("joji", ignoreCase = true) shouldBe true
    }

    @Test
    fun `parses a page from the Max-Schmeling-Halle domain`() {
        val show =
            scrape(
                "velomax-detail-show.html",
                "https://www.max-schmeling-halle.de/events/event/die-nervigen-max-schmeling-halle-2026-10-23",
                VelomaxHall.MAX_SCHMELING_HALLE
            )
        show.shouldNotBeNull()
        show.eventDate shouldBe LocalDate.of(2026, 10, 23)
        show.sourceId shouldBe "max_schmeling_halle:die-nervigen-max-schmeling-halle-2026-10-23"
        show.startTime.shouldNotBeNull()
        // The button's href is a bare host, with no scheme.
        show.ticketUrl shouldBe "https://dienervigen.myticket.de"
    }

    @Test
    fun `keeps the page's heading and italic in the description (#5983)`() {
        val nimo =
            scrape(
                "velomax-detail-statement.html",
                "https://www.velodrom.de/events/event/nimo-velodrom-2026-12-11",
                VelomaxHall.VELODROM
            ).shouldNotBeNull()
        val description = nimo.description.shouldNotBeNull()

        description shouldStartWith "## Statement von Nimo:\n\n_Liebe Fans,_\n\n_ich muss euch heute leider mitteilen,"
        description shouldContain "_**Alle bereits gekauften Tickets behalten ihre Gültigkeit.** Sobald"
    }

    @Test
    fun `takes the hall's Tickets button whatever its shop, but no shop linked only in the prose (#5108)`() {
        val url = "https://www.velodrom.de/events/event/x-2026-01-01"

        fun ticketUrlOf(button: String): String? {
            val html =
                """
                <html><body><div itemtype="https://schema.org/Event" itemscope>
                  <h1 itemprop="name">Act</h1>
                  <div class="eventSingle">
                    <div class="ticket-link">$button</div>
                    <div class="event-content"><p>Mehr unter <a href="https://www.myticket.de/de/act-tickets">myticket</a>.</p></div>
                    <div itemprop="organizer"><meta itemprop="url" content="https://www.promoter.de"></div>
                  </div>
                </div></body></html>
                """.trimIndent()
            return scraper.scrape(Jsoup.parse(html, url), url, VelomaxHall.VELODROM)?.ticketUrl
        }
        ticketUrlOf("""<a class="event-ticket available" href="https://shop.myticket.de/selection/event/seat?perfId=1">Tickets</a>""") shouldBe
            "https://shop.myticket.de/selection/event/seat?perfId=1"
        ticketUrlOf("""<a class="event-ticket soldout" href="https://shop.paulahartmann.de/tickets">ausverkauft</a>""") shouldBe
            "https://shop.paulahartmann.de/tickets"
        ticketUrlOf("").shouldBeNull()
    }

    @Test
    fun `keeps a duo billed as support with und as one act`() {
        // Event 2386: `Maēl und Jonas` is the duo Maël & Jonas, not two support acts.
        val url = "https://www.max-schmeling-halle.de/events/event/nico-santos-max-schmeling-halle-2026-10-30"
        val html =
            """
            <html><body><div itemtype="https://schema.org/Event" itemscope>
              <h1 itemprop="name">Nico Santos</h1>
              <p class="subheader h2" itemprop="alternateName">POV: ARENA TOUR 2026<br />Support: Maēl und Jonas</p>
              <time itemprop="startDate" datetime="2026-10-30 20:00:00">20:00 Uhr</time>
            </div></body></html>
            """.trimIndent()
        val event = scraper.scrape(Jsoup.parse(html, url), url, VelomaxHall.MAX_SCHMELING_HALLE).shouldNotBeNull()
        event.artists.map { it.name to it.role } shouldContainExactly
            listOf("Nico Santos" to ArtistRole.HEADLINER, "Maēl und Jonas" to ArtistRole.SUPPORT)
    }

    @Test
    fun `leaves a video's caption out of the description but keeps prose beside a video (event 16284)`() {
        val url = "https://www.max-schmeling-halle.de/events/event/dream-theater-max-schmeling-halle-2027-10-26"

        fun descriptionWith(textBesideVideo: String): String? {
            val html =
                """
                <html><body><div itemtype="https://schema.org/Event" itemscope>
                  <h1 itemprop="name">Dream Theater</h1>
                  <div class="eventSingle"><div class="event-content">
                    <div class="content-element ce-text"><p>Seit Mitte der 1980er-Jahre verbinden Dream Theater Metal und Progressive Rock.</p></div>
                    <div class="content-element ce-textmedia"><div class="ce-textmedia ce-right ce-intext">
                      <div class="ce-gallery"><figure class="video"><div class="video-embed">
                        <iframe src="https://www.youtube-nocookie.com/embed/x" title="Dream Theater - Night Terror (Official Video)"></iframe>
                      </div></figure></div>
                      <div class="ce-bodytext">$textBesideVideo</div>
                    </div></div>
                  </div></div>
                </div></body></html>
                """.trimIndent()
            return scraper.scrape(Jsoup.parse(html, url), url, VelomaxHall.MAX_SCHMELING_HALLE)?.description
        }
        val prose =
            "Drei rosa Sturmmasken, keine Ahnung, wer dahintersteckt, und trotzdem längst nicht mehr zu übersehen: " +
                "die Band hat sich vom Geheimtipp zum Phänomen gespielt."

        descriptionWith("<p>Dream Theater - Night Terror</p>") shouldBe
            "Seit Mitte der 1980er-Jahre verbinden Dream Theater Metal und Progressive Rock."
        descriptionWith("<p>Thirty Seconds To Mars</p><p>Europa Tour-trailer&nbsp;</p>") shouldBe
            "Seit Mitte der 1980er-Jahre verbinden Dream Theater Metal und Progressive Rock."
        // Each paragraph of the description is a line of its own (#4778).
        descriptionWith("<p>$prose</p><p>&nbsp;</p>").shouldNotBeNull().lines().filter(String::isNotBlank) shouldContainExactly
            listOf("Seit Mitte der 1980er-Jahre verbinden Dream Theater Metal und Progressive Rock.", prose)
    }

    @Test
    fun `parses a page from the UFO domain`() {
        val reezy =
            scrape(
                "velomax-detail-ufo.html",
                "https://www.ufo-velodrom.de/events/event/reezy-ufo-2026-09-12",
                VelomaxHall.UFO_IM_VELODROM
            )
        reezy.shouldNotBeNull()
        reezy.eventDate shouldBe LocalDate.of(2026, 9, 12)
        reezy.sourceId shouldBe "ufo_im_velodrom:reezy-ufo-2026-09-12"
        reezy.imageUrl.shouldNotBeNull() shouldStartWith "https://www.ufo-velodrom.de/"
    }

    @Test
    fun `stores a rescheduled show whose note moves it to another house as relocated there (#6215)`() {
        val url = "https://www.velodrom.de/events/event/phoebe-bridgers-velodrom-2026-12-09"
        val event = scrape("velomax-detail-relocated.html", url, VelomaxHall.VELODROM).shouldNotBeNull()
        event.status shouldBe "POSTPONED"
        val stored = event.toEventEntity(venueId = 1, venueSlug = "velodrom", eventSourceId = 1)
        stored.status shouldBe "RELOCATED"
        stored.relocatedTo shouldBe "Uber Arena"
        stored.relocatedOn shouldBe LocalDate.of(2026, 12, 10)
    }

    @Test
    fun `returns null for a page without a schema-org Event block`() {
        val url = "https://www.velodrom.de/events/event/joji-velodrom-2026-08-29"
        scraper.scrape(Jsoup.parse("<html><body><main></main></body></html>", url), url, VelomaxHall.VELODROM).shouldBeNull()
    }

    @Test
    fun `maps the schema-org status vocabulary rather than German prose`() {
        val url = "https://www.velodrom.de/events/event/x-2026-01-01"

        fun statusOf(status: String): String? {
            val html =
                """
                <html><body><div itemtype="https://schema.org/Event" itemscope>
                  <h1 itemprop="name">Act</h1>
                  <meta itemprop="eventStatus" content="https://schema.org/$status">
                  <time itemprop="startDate" datetime="2026-01-01 20:00:00">20:00 Uhr</time>
                </div></body></html>
                """.trimIndent()
            return scraper.scrape(Jsoup.parse(html, url), url, VelomaxHall.VELODROM)?.status
        }
        statusOf("EventScheduled") shouldBe "SCHEDULED"
        statusOf("EventCancelled") shouldBe "CANCELLED"
        statusOf("EventPostponed") shouldBe "POSTPONED"
        statusOf("EventRescheduled") shouldBe "POSTPONED"
    }
}
