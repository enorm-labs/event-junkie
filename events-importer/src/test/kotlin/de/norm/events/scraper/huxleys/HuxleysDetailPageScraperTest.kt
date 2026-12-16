package de.norm.events.scraper.huxleys

import de.norm.events.event.ArtistRole
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.UNRESOLVED_EVENT_DATE
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldStartWith
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalTime

/**
 * Unit tests for [HuxleysDetailPageScraper].
 *
 * Uses real `/event/<slug>` snapshots covering a plain show, a sold-out one, a cancelled one, and
 * one that both states a price and is relocated. The taxonomy assertions matter most: genre and
 * promoter exist only as slugs on the `article` element, so they are what a theme change would
 * silently drop.
 */
class HuxleysDetailPageScraperTest {
    private val scraper = HuxleysDetailPageScraper()

    private fun scrape(
        fixture: String,
        slug: String
    ): ScrapedEvent? {
        val url = "https://huxleysneuewelt.de/event/$slug"
        return scraper.scrape(fixtureDocument("huxleys/$fixture", url), url)
    }

    @Test
    fun `parses every field of a detail page`() {
        val thievery = scrape("huxleys-detail-soldout.html", "2026-08-02-thievery-corporation")
        thievery.shouldNotBeNull()
        // The page renders no heading; the title comes from og:title minus the site suffix.
        thievery.title shouldBe "Thievery Corporation"
        thievery.subtitle shouldBe "30TH ANNIVERSARY TOUR"
        thievery.eventType shouldBe "CONCERT"
        thievery.eventDate shouldBe LocalDate.of(2026, 8, 2)
        thievery.startTime shouldBe LocalTime.of(20, 0)
        thievery.doorsTime shouldBe LocalTime.of(19, 0)
        thievery.soldOut shouldBe true
        thievery.sourceId shouldBe "huxleys:2026-08-02-thievery-corporation"
        thievery.description.shouldNotBeNull() shouldStartWith "Zeitgeistige Clubkultur"
        // Each paragraph of `.event-content` is a line of its own (#4778).
        thievery.description.lines().size shouldBeGreaterThan 1
        thievery.imageUrl.shouldNotBeNull() shouldStartWith "https://huxleysneuewelt.de/wp-content/uploads/"
        thievery.ticketUrl.shouldNotBeNull() shouldStartWith "https://www.eventim.de/"
    }

    @Test
    fun `reads genre and promoter from the article's taxonomy slugs`() {
        val thievery = scrape("huxleys-detail-soldout.html", "2026-08-02-thievery-corporation")
        thievery.shouldNotBeNull()
        thievery.genre shouldBe "Electronic, Fusion, Indietronica"
        thievery.promoters shouldContainExactly listOf("Trinity Music")
    }

    @Test
    fun `reads the promoter from the hero credit, keeping its own spelling`() {
        val kard = scrape("huxleys-detail-simple.html", "2026-09-01-kard")
        kard.shouldNotBeNull()
        kard.genre shouldBe "Kpop"
        kard.promoters shouldContainExactly listOf("Concert Concept Veranstaltungs-GmbH")
        kard.subtitle shouldBe "Europe Tour"
        kard.startTime shouldBe LocalTime.of(19, 30)
        kard.doorsTime shouldBe LocalTime.of(18, 30)
    }

    @Test
    fun `reads a cancelled show from its badge`() {
        val rockLegends = scrape("huxleys-detail-cancelled.html", "2026-11-06-rock-legends")
        rockLegends.shouldNotBeNull()
        rockLegends.status shouldBe "CANCELLED"
        rockLegends.soldOut shouldBe false
        rockLegends.promoters shouldContainExactly listOf("Manfred Hertlein Veranstaltungs GmbH")
        // This page carries no genre taxonomy at all.
        rockLegends.genre.shouldBeNull()
        // The page sets its notice and its line-up in bold (#5983).
        rockLegends.description.shouldNotBeNull() shouldContain "\n\n**Joe Lynn Turner (Ex-RAINBOW)**\nJoe Lynn Turner – die ehemalige Stimme"
    }

    @Test
    fun `bills no act for a package tour named as the title`() {
        // Only the page's prose names the five performers (#4513).
        val rockLegends = scrape("huxleys-detail-cancelled.html", "2026-11-06-rock-legends")
        rockLegends.shouldNotBeNull()
        rockLegends.title shouldBe "Rock Legends"
        rockLegends.artists.shouldBeEmpty()
    }

    @Test
    fun `parses a stated price and keeps the fee qualifier as a note`() {
        val currentJoys = scrape("huxleys-detail-relocated.html", "2026-08-18-current-joys")
        currentJoys.shouldNotBeNull()
        currentJoys.pricePresale shouldBe BigDecimal("28")
        currentJoys.priceBoxOffice.shouldBeNull()
        currentJoys.priceNote shouldBe "VVK: 28 € (zzgl. Gebühr)"
        currentJoys.free shouldBe false
    }

    @Test
    fun `leaves prices null when the page states none`() {
        val kard = scrape("huxleys-detail-simple.html", "2026-09-01-kard")
        kard.shouldNotBeNull()
        kard.pricePresale.shouldBeNull()
        kard.priceBoxOffice.shouldBeNull()
        kard.priceNote.shouldBeNull()
    }

    @Test
    fun `reads the promoter's full name where the taxonomy slug lost its first word`() {
        // The Dresden Dolls: the hero credits "Konzertbüro Schoneberg presents", the slug is
        // `promoters-schoneberg` — a Berlin district, not a promoter (#1139).
        val dolls = scrape("huxleys-detail-schoneberg.html", "2026-09-05-the-dresden-dolls")
        dolls.shouldNotBeNull()
        dolls.promoters shouldContainExactly listOf("Konzertbüro Schoneberg")
    }

    @Test
    fun `falls back to the taxonomy slug when the hero shows no credit`() {
        val html =
            """
            <html><head><title>Some Act - Huxleys Neue Welt</title></head><body>
              <article class="post-1 event promoters-trinity-music"><div class="details"></div></article>
            </body></html>
            """.trimIndent()
        val event =
            scraper.scrape(
                Jsoup.parse(html, "https://huxleysneuewelt.de/event/2026-09-05-some-act"),
                "https://huxleysneuewelt.de/event/2026-09-05-some-act"
            )
        event.shouldNotBeNull()
        event.promoters shouldContainExactly listOf("Trinity Music")
    }

    @Test
    fun `does not read the media presenters as promoters`() {
        // The page also carries presenters-bedroomdisco / -bytefm / -diffus / -rausgegangen.
        val currentJoys = scrape("huxleys-detail-relocated.html", "2026-08-18-current-joys")
        currentJoys.shouldNotBeNull()
        currentJoys.promoters shouldContainExactly listOf("Puschen")
    }

    @Test
    fun `reads the date from the Datum line when the permalink is a bare post id`() {
        val palace = scrape("huxleys-detail-id-only.html", "9740")
        palace.shouldNotBeNull()
        palace.title shouldBe "PALACE"
        palace.eventDate shouldBe LocalDate.of(2027, 3, 10)
        palace.startTime shouldBe LocalTime.of(20, 0)
        palace.doorsTime shouldBe LocalTime.of(19, 0)
        palace.sourceId shouldBe "huxleys:9740"
    }

    @Test
    fun `prefers the slug's date over the Datum line`() {
        val event = scrapeInline(slug = "2026-09-05-some-act", dateLine = "Do. 01.10.2026")
        event.shouldNotBeNull()
        event.eventDate shouldBe LocalDate.of(2026, 9, 5)
    }

    @Test
    fun `reads a Datum line without a weekday`() {
        scrapeInline(slug = "9741", dateLine = "10.03.2027").shouldNotBeNull().eventDate shouldBe LocalDate.of(2027, 3, 10)
    }

    @Test
    fun `keeps the printed date when the Datum line's weekday disagrees and no neighbouring month fits`() {
        // 10.03.2027 is a Wednesday; neither February nor April 10th is a Monday.
        scrapeInline(slug = "9742", dateLine = "Mo. 10.03.2027").shouldNotBeNull().eventDate shouldBe LocalDate.of(2027, 3, 10)
    }

    @Test
    fun `leaves the date unresolved for a bare post id without a Datum line`() {
        scrapeInline(slug = "9743", dateLine = null).shouldNotBeNull().eventDate shouldBe UNRESOLVED_EVENT_DATE
    }

    @Test
    fun `reads 00 00 for doors and start as no time`() {
        // Event 11982: the editor left both fields at 00:00 on a Saturday night.
        val event = scrapeInline(slug = "2026-10-31-la-casa-del-perreo-halloween-2", dateLine = null, times = "<b>Beginn:</b> 00:00 <b>Einlass:</b> 00:00")
        event.shouldNotBeNull()
        event.startTime.shouldBeNull()
        event.doorsTime.shouldBeNull()
    }

    @Test
    fun `types a night tagged party as a party, with no act made from its name`() {
        // Event 11982: "LA CASA DEL PERREO HALLOWEEN" is a club night, not an act.
        val event = scrapeInline(slug = "2026-10-31-la-casa-del-perreo-halloween-2", dateLine = null, tags = "event-tags-party event-tags-reggaeton")
        event.shouldNotBeNull()
        event.eventType shouldBe "PARTY"
        event.genre shouldBe "Party, Reggaeton"
        event.artists.shouldBeEmpty()
    }

    @Test
    fun `types a night tagged podcast as a show, billing the host`() {
        // Event 14046: a football talk tour, tagged only `podcast`.
        val event = scrapeInline(slug = "2027-12-07-arnd-zeigler", dateLine = null, tags = "event-tags-podcast", title = "Arnd Zeigler")
        event.shouldNotBeNull()
        event.eventType shouldBe "SHOW"
        event.genre shouldBe "Podcast"
        event.artists.map { it.name } shouldContainExactly listOf("Arnd Zeigler")
    }

    @Test
    fun `types an interpretation credit as a show, billing no act from the work`() {
        // Event 18794: the tour name credits the Vollplaybacktheater; the title is the radio play it stages (#6680).
        val wecker = scrape("huxleys-detail-interpretiert.html", "2027-12-06-die-drei-und-der-seltsame-wecker")
        wecker.shouldNotBeNull()
        wecker.subtitle shouldBe "DAS VPT INTERPRETIERT:"
        wecker.eventType shouldBe "SHOW"
        wecker.artists.shouldBeEmpty()
    }

    @Test
    fun `reads an interpretation credit with or without its article and colon`() {
        listOf("DAS VPT INTERPRETIERT:", "Vollplaybacktheater interpretiert", "die Company interpretiert:").forEach {
            isInterpretationCredit(it) shouldBe true
        }
        listOf(null, "INTERPRETIERT:", "Europe Tour", "Bach interpretiert von Glenn Gould").forEach {
            isInterpretationCredit(it) shouldBe false
        }
    }

    @Test
    fun `keeps a concert tagged with a genre a concert`() {
        scrapeInline(slug = "2026-09-05-some-act", dateLine = null, tags = "event-tags-indie-pop").shouldNotBeNull().eventType shouldBe "CONCERT"
    }

    private fun scrapeInline(
        slug: String,
        dateLine: String?,
        times: String = "<b>Beginn:</b> 20:00",
        tags: String = "",
        title: String = "Some Act"
    ): ScrapedEvent? {
        val url = "https://huxleysneuewelt.de/event/$slug"
        val datum = dateLine?.let { "<b>Datum:</b> $it<br>" }.orEmpty()
        val html =
            """
            <html><head><meta property="og:title" content="$title - Huxleys Neue Welt"></head>
            <body><article class="event $tags"><div class="event-info"><p>$datum$times</p></div></article></body></html>
            """.trimIndent()
        return scraper.scrape(Jsoup.parse(html, url), url)
    }

    @Test
    fun `returns null for a page without an event article`() {
        val url = "https://huxleysneuewelt.de/event/2026-08-02-thievery-corporation"
        scraper.scrape(Jsoup.parse("<html><body><main></main></body></html>", url), url).shouldBeNull()
    }

    @Test
    fun `derives no artists when the page has no support line`() {
        val kard = scrape("huxleys-detail-simple.html", "2026-09-01-kard")
        kard.shouldNotBeNull()
        // A CONCERT title is still the headliner; the tour name is not an act.
        kard.artists.map { it.name } shouldContainExactly listOf("KARD")
        kard.artists.filter { it.role == ArtistRole.SUPPORT }.shouldBeEmpty()
    }
}
