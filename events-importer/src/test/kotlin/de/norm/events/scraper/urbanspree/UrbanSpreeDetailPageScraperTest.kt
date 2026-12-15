package de.norm.events.scraper.urbanspree

import de.norm.events.event.ArtistRole
import de.norm.events.event.EventStatus
import de.norm.events.event.EventType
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
import org.jsoup.nodes.Document
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalTime

/**
 * Unit tests for [UrbanSpreeDetailPageScraper], parsing saved snapshots of
 * `/program/concerts/<slug>.html` detail pages.
 */
class UrbanSpreeDetailPageScraperTest {
    private val scraper = UrbanSpreeDetailPageScraper()

    private val concertUrl = "https://www.urbanspree.com/program/concerts/twin-noir-hinfort-urban-spree,-berlin.html"
    private val cancelledUrl = "https://www.urbanspree.com/program/concerts/som-berlin-urban-spree.html"
    private val freeUrl = "https://www.urbanspree.com/program/concerts/this-eternal-decay-(-dark-wave-it)-night-nail-(dark-wave-us/de).html"

    private val klubnachtUrl = "https://www.urbanspree.com/program/concerts/urban-spree-klubnacht-005.html"

    @Test
    fun `scrape resolves a club night's 23-59 placeholder and bills its DJ sets`() {
        val event = scraper.scrape(fixtureDocument("urbanspree/urbanspree-detail-klubnacht.html", klubnachtUrl), klubnachtUrl).shouldNotBeNull()

        event.eventDate shouldBe LocalDate.of(2026, 9, 25)
        event.startTime shouldBe LocalTime.of(21, 0)
        event.eventType shouldBe EventType.PARTY.name
        event.artists.map { it.name to it.role } shouldContainExactly
            listOf("Albert Kraft" to ArtistRole.DJ, "Key Clef" to ArtistRole.DJ, "Daraio" to ArtistRole.DJ)
    }

    @Test
    fun `scrape keeps 23-59 when the description's stamp names another date`() {
        val document = fixtureDocument("urbanspree/urbanspree-detail-klubnacht.html", klubnachtUrl)
        document.selectFirst(".rte.tv-content p:contains(25.09.26)")!!.text("26.09.26 21:00 — LATE")

        scraper.scrape(document, klubnachtUrl).shouldNotBeNull().startTime shouldBe LocalTime.of(23, 59)
    }

    private val coBrandedUrl = "https://www.urbanspree.com/program/concerts/human-tree-x-urban-spree-klubnacht.html"

    @Test
    fun `scrape bills a co-branded Klubnacht's featured acts instead of its title`() {
        val event = scraper.scrape(fixtureDocument("urbanspree/urbanspree-detail-cobranded-klubnacht.html", coBrandedUrl), coBrandedUrl).shouldNotBeNull()

        event.title shouldBe "Human Tree x Urban Spree Klubnacht"
        event.sourceId shouldBe "urban_spree:concerts/human-tree-x-urban-spree-klubnacht"
        event.eventType shouldBe EventType.PARTY.name
        event.promoters shouldContainExactly listOf("Human Tree", "Urban Spree")
        event.artists.map { it.name to it.role } shouldContainExactly
            listOf("Bam Bam’s Boogie" to ArtistRole.HEADLINER, "Delta Division" to ArtistRole.HEADLINER, "N Ska" to ArtistRole.HEADLINER)
    }

    @Test
    fun `scrape bills nobody for a co-branded Klubnacht whose description names no line-up`() {
        val document = fixtureDocument("urbanspree/urbanspree-detail-cobranded-klubnacht.html", coBrandedUrl)
        document.selectFirst(".rte.tv-content")!!.text("A night of live music and club culture.")

        scraper
            .scrape(document, coBrandedUrl)
            .shouldNotBeNull()
            .artists
            .shouldBeEmpty()
    }

    private val bracketUrl = "https://www.urbanspree.com/program/concerts/urban-spree-klubnacht-(kim,-kyra).html"

    @Test
    fun `scrape types a Klubnacht as a party and bills the DJs in its title's bracket`() {
        val event = scraper.scrape(fixtureDocument("urbanspree/urbanspree-detail-klubnacht-bracket.html", bracketUrl), bracketUrl).shouldNotBeNull()

        event.title shouldBe "Urban Spree KLUBNACHT (Kim, Kyra)"
        event.eventType shouldBe EventType.PARTY.name
        event.artists.map { it.name to it.role } shouldContainExactly listOf("Kim" to ArtistRole.DJ, "Kyra" to ArtistRole.DJ)
    }

    @Test
    fun `scrape prefers a Klubnacht's running order to its title's bracket`() {
        val document = fixtureDocument("urbanspree/urbanspree-detail-klubnacht.html", klubnachtUrl)
        document.selectFirst("#pseudo-card h1.title")!!.text("Urban Spree KLUBNACHT (Kim & Kyra)")

        scraper
            .scrape(document, klubnachtUrl)
            .shouldNotBeNull()
            .artists
            .map { it.name } shouldContainExactly
            listOf("Albert Kraft", "Key Clef", "Daraio")
    }

    @Test
    fun `scrape keeps a concert's type and title acts when its title ends in a bracket`() {
        val document = fixtureDocument("urbanspree/urbanspree-detail-concert.html", concertUrl)
        document.selectFirst("#pseudo-card h1.title")!!.text("Coilguns (CH)")

        val event = scraper.scrape(document, concertUrl).shouldNotBeNull()
        event.eventType shouldBe EventType.CONCERT.name
        event.artists.map { it.name to it.role } shouldContainExactly listOf("Coilguns" to ArtistRole.HEADLINER)
    }

    private val albumReleaseUrl = "https://www.urbanspree.com/program/concerts/primaterra-album-release-celebration.html"

    @Test
    fun `scrape bills the act of an album release, not the whole title (#6626)`() {
        val event = scraper.scrape(fixtureDocument("urbanspree/urbanspree-detail-album-release.html", albumReleaseUrl), albumReleaseUrl).shouldNotBeNull()

        event.title shouldBe "PRIMATERRA - Album Release Celebration"
        event.eventType shouldBe EventType.CONCERT.name
        event.eventDate shouldBe LocalDate.of(2027, 1, 15)
        event.artists.map { it.name to it.role } shouldContainExactly listOf("PRIMATERRA" to ArtistRole.HEADLINER)
        // The page's own Promoter row names the band.
        event.promoters shouldContainExactly listOf("Primaterra")
    }

    private fun scrapeConcert() = scraper.scrape(fixtureDocument("urbanspree/urbanspree-detail-concert.html", concertUrl), concertUrl)

    @Test
    fun `scrape reads all fields of a fully populated detail page`() {
        val event = scrapeConcert().shouldNotBeNull()

        event.title shouldBe "TWIN NOIR + HINFORT"
        event.eventType shouldBe EventType.CONCERT.name
        event.eventDate shouldBe LocalDate.of(2026, 12, 12)
        event.startTime shouldBe LocalTime.of(20, 0)
        event.pricePresale shouldBe BigDecimal("25.00")
        event.free shouldBe false
        event.status shouldBe EventStatus.SCHEDULED.name
        event.ticketUrl.shouldNotBeNull() shouldStartWith "https://shotgun.live/en/events/twin-noir-hinfort-cassiopeia-berlin"
        event.promoters shouldContainExactly listOf("Aufnahme + wiedergabe")
        event.description.shouldNotBeNull() shouldContain "Berlin-based project TWIN NOIR transforms analog rawness"
        // Each paragraph and line of the description is a line of its own (#4778).
        event.description
            .shouldNotBeNull()
            .lines()
            .size shouldBeGreaterThan 1
        event.sourceUrl shouldBe concertUrl
        event.sourceId shouldBe "urban_spree:concerts/twin-noir-hinfort-urban-spree,-berlin"
        // Root-relative image path resolved through the page's <base> tag.
        event.imageUrl.shouldNotBeNull() shouldStartWith "https://www.urbanspree.com/assets/components/phpthumbof/cache/IMG_1389."
    }

    @Test
    fun `scrape splits a co-billed title into headliner artists`() {
        // The hero title is untruncated here, unlike the listing card's ellipsised copy.
        scrapeConcert().shouldNotBeNull().artists.map { it.name to it.role } shouldContainExactly
            listOf("TWIN NOIR" to ArtistRole.HEADLINER, "HINFORT" to ArtistRole.HEADLINER)
    }

    @Test
    fun `scrape reads the date from the hero rather than the upcoming-events slider`() {
        // The page re-renders the whole listing as an "upcoming events" slider using the same
        // card markup, whose first entry is a different event dated 2027-04-23.
        scrapeConcert().shouldNotBeNull().eventDate shouldBe LocalDate.of(2026, 12, 12)
    }

    @Test
    fun `scrape reads a cancelled event's status and promoter`() {
        val event = scraper.scrape(fixtureDocument("urbanspree/urbanspree-detail-cancelled.html", cancelledUrl), cancelledUrl).shouldNotBeNull()

        event.status shouldBe EventStatus.CANCELLED.name
        event.title shouldBe "SOM"
        event.artists.map { it.name } shouldContainExactly listOf("SOM")
        event.promoters shouldContainExactly listOf("Landstreicher Konzerte")
        // A cancelled show keeps its price and ticket link — the shop handles refunds.
        event.pricePresale shouldBe BigDecimal("29.90")
    }

    @Test
    fun `splits two promoters joined with an ampersand and keeps a plus inside one name`() {
        val document = fixtureDocument("urbanspree/urbanspree-detail-concert.html", concertUrl)
        document.select(".info-data").first { it.text() == "Aufnahme + wiedergabe" }.text("Positive Transmitter & Crunch Tapes")

        scraper.scrape(document, concertUrl).shouldNotBeNull().promoters shouldContainExactly
            listOf("Positive Transmitter", "Crunch Tapes")
        // The fixture's own value is one label, and stays one promoter (asserted above).
        scrapeConcert().shouldNotBeNull().promoters shouldContainExactly listOf("Aufnahme + wiedergabe")
    }

    // #1356: one party name carries the venue's own join character.
    @Test
    fun `keeps a single name that carries an ampersand whole`() {
        val document = fixtureDocument("urbanspree/urbanspree-detail-concert.html", concertUrl)
        document.select(".info-data").first { it.text() == "Aufnahme + wiedergabe" }.text("Pure Obsessions & Red Nights")

        scraper.scrape(document, concertUrl).shouldNotBeNull().promoters shouldContainExactly listOf("Pure Obsessions & Red Nights")
    }

    @Test
    fun `scrape flags free entry and drops the empty ticket link`() {
        val event = scraper.scrape(fixtureDocument("urbanspree/urbanspree-detail-free.html", freeUrl), freeUrl).shouldNotBeNull()

        event.free shouldBe true
        event.pricePresale.shouldBeNull()
        // The venue always renders the "Buy tickets" anchor; with href="" it must not
        // resolve to the site root via the page's <base> tag.
        event.ticketUrl.shouldBeNull()
        event.eventDate shouldBe LocalDate.of(2026, 9, 25)
        event.startTime shouldBe LocalTime.of(21, 0)
        event.sourceId shouldBe "urban_spree:concerts/this-eternal-decay-(-dark-wave-it)-night-nail-(dark-wave-us/de)"
    }

    @Test
    fun `scrape bills a title's support note as support artists instead of gluing it onto the headliner`() {
        val html =
            """
            <html><head><base href="https://www.urbanspree.com/"></head><body><div id="pseudo-card">
              <div class="parent-name">Concerts</div>
              <h1 class="title">WISBORG Phantomschmerz Tour - BERLIN | Special Guest: The Fright</h1>
              <div class="ct-dates"><ul>
                <li class="list-group-item infos">Nov 21, 2026</li>
                <li class="list-group-item infos">20:00</li>
              </ul></div>
            </div></body></html>
            """.trimIndent()

        val event = scraper.scrape(Jsoup.parse(html, concertUrl), concertUrl).shouldNotBeNull()

        // The mid-title city is now a trailing tail of the headline, so it is stripped too.
        event.title shouldBe "WISBORG Phantomschmerz Tour"
        event.subtitle shouldBe "| Special Guest: The Fright"
        event.artists.map { it.name to it.role } shouldContainExactly
            listOf("WISBORG" to ArtistRole.HEADLINER, "The Fright" to ArtistRole.SUPPORT)
    }

    private fun detailPage(
        title: String,
        description: String = ""
    ): Document =
        Jsoup.parse(
            """
            <html><head><base href="https://www.urbanspree.com/"></head><body><div id="pseudo-card">
              <div class="parent-name">Concerts</div>
              <h1 class="title">$title</h1>
              <div class="ct-dates"><ul>
                <li class="list-group-item infos">Nov 4, 2026</li>
                <li class="list-group-item infos">20:00</li>
              </ul></div>
            </div><div class="rte tv-content"><p>$description</p></div></body></html>
            """.trimIndent(),
            concertUrl
        )

    // #3704 — the three nights the issue names.
    @Test
    fun `scrape bills the act without the show name after it`() {
        val event = scraper.scrape(detailPage("Winona Riders - El Sueño de Dominar el Planeta se Renueva"), concertUrl).shouldNotBeNull()

        event.title shouldBe "Winona Riders - El Sueño de Dominar el Planeta se Renueva"
        event.artists.map { it.name to it.role } shouldContainExactly listOf("Winona Riders" to ArtistRole.HEADLINER)
    }

    @Test
    fun `scrape bills the headliner without its Live Berlin tail and keeps the featured acts`() {
        val title = "DIAMONDSONYMYDICK LIVE BERLIN ft. Aachen demon, Psyke, Lil Jibo, 1dontlie"
        val event = scraper.scrape(detailPage(title), concertUrl).shouldNotBeNull()

        event.artists.first().name shouldBe "DIAMONDSONYMYDICK"
        event.artists.drop(1).map { it.name } shouldContainExactly listOf("Aachen demon", "Psyke", "Lil Jibo", "1dontlie")
    }

    @Test
    fun `scrape bills the act of a Releaseshow title, keeps its guests and leaves the title`() {
        val title = "FRIBERTY “FRIBERTY I”-Releaseshow featuring Kiki Bohemia & Pola Lia Schulten"
        val event = scraper.scrape(detailPage(title), concertUrl).shouldNotBeNull()

        event.title shouldBe title
        event.artists.map { it.name } shouldContainExactly listOf("FRIBERTY", "Kiki Bohemia", "Pola Lia Schulten")
    }

    @Test
    fun `scrape bills the DJ above each bio of a Klubnacht`() {
        val description =
            "◼︎ 23.10.26 ⏱ 00:00 — LATE One night of dub textures. ALBERT KRAFT — DJ SET Originally from Mexico and raised in " +
                "Ecuador, Albert Kraft is a DJ and producer drawn to experimental sounds. MARIO MANARA (MNR) — DJ SET Mario Manara, " +
                "also known as MNR, is an Italian DJ on Mojuba Records. ◼︎ KLUB — from 00:00 Albert Kraft Mario Manara (MNR)"
        val event = scraper.scrape(detailPage("Urban Spree KLUBNACHT 23.10.2026", description), concertUrl).shouldNotBeNull()

        event.eventType shouldBe EventType.PARTY.name
        event.artists.map { it.name to it.role } shouldContainExactly listOf("Albert Kraft" to ArtistRole.DJ, "Mario Manara (MNR)" to ArtistRole.DJ)
    }

    @Test
    fun `scrape returns null when the page carries no event hero`() {
        val html = """<html><body><main><h1>Page not found</h1></main></body></html>"""

        scraper.scrape(Jsoup.parse(html, concertUrl), concertUrl).shouldBeNull()
    }

    @Test
    fun `scrape returns null when the hero has no title`() {
        val html = """<html><body><div id="pseudo-card"><div class="parent-name">Concerts</div></div></body></html>"""

        scraper.scrape(Jsoup.parse(html, concertUrl), concertUrl).shouldBeNull()
    }

    @Test
    fun `scrape leaves the date unresolved when the hero date cannot be parsed`() {
        val html =
            """
            <html><body><div id="pseudo-card">
              <h1 class="title">Mystery Show</h1>
              <div class="ct-dates"><ul><li class="list-group-item infos">soon</li></ul></div>
            </div></body></html>
            """.trimIndent()

        val event = scraper.scrape(Jsoup.parse(html, concertUrl), concertUrl).shouldNotBeNull()

        // The importer overwrites this with the listing card's machine-readable date.
        event.eventDate shouldBe de.norm.events.scraper.UNRESOLVED_EVENT_DATE
    }

    @Test
    fun `scrape reads the hero time as doors when the description opens with a clock-first pair`() {
        val url = "https://www.urbanspree.com/program/concerts/otha-berlin-urban-spree.html"
        val event = scraper.scrape(fixtureDocument("urbanspree/urbanspree-detail-doors-clock-first.html", url), url).shouldNotBeNull()

        event.doorsTime shouldBe LocalTime.of(19, 0)
        event.startTime shouldBe LocalTime.of(20, 0)
    }

    @Test
    fun `scrape reads the hero time as doors when the description opens with a labelled pair`() {
        val url = "https://www.urbanspree.com/program/concerts/banda-entopica-urban-spree-berlin.html"
        val event = scraper.scrape(fixtureDocument("urbanspree/urbanspree-detail-doors-labelled.html", url), url).shouldNotBeNull()

        event.doorsTime shouldBe LocalTime.of(20, 0)
        event.startTime shouldBe LocalTime.of(21, 0)
    }

    @Test
    fun `scrape keeps the hero time as the start when the pair's doors differ from it`() {
        val url = "https://www.urbanspree.com/program/concerts/banda-entopica-urban-spree-berlin.html"
        val document = fixtureDocument("urbanspree/urbanspree-detail-doors-labelled.html", url)
        document.select("#pseudo-card .ct-dates li.infos")[1].text("19:00")
        val event = scraper.scrape(document, url).shouldNotBeNull()

        event.doorsTime.shouldBeNull()
        event.startTime shouldBe LocalTime.of(19, 0)
    }

    private val exhibitionUrl = "https://www.urbanspree.com/program/exhibitions/wholetrain-20.html"

    private fun exhibitionPage(vernissage: String = "Nov 06, 2026 18:00"): Document =
        fixtureDocument("urbanspree/urbanspree-detail-exhibition-vernissage.html", exhibitionUrl).also { document ->
            document.select(".ct-info .info-data").first { it.text() == "Nov 06, 2026 18:00" }.text(vernissage)
        }

    private fun scrapeExhibition(
        document: Document = exhibitionPage(),
        listedType: String? = EventType.EXHIBITION.name
    ) = scraper.scrape(document, exhibitionUrl, listedType).shouldNotBeNull()

    @Test
    fun `scrape reads a listed exhibition's start from the Vernissage row`() {
        val event = scrapeExhibition()

        // The category slot of this page names the artists, so the type comes from the card.
        event.eventType.shouldBeNull()
        event.eventDate shouldBe LocalDate.of(2026, 11, 6)
        event.startTime shouldBe LocalTime.of(18, 0)
        event.endTime.shouldBeNull()
    }

    @Test
    fun `scrape reads the Vernissage row of a page whose own category says exhibition`() {
        val document = exhibitionPage().also { it.selectFirst("#pseudo-card .parent-name")!!.text("Exhibitions") }

        scrapeExhibition(document, listedType = null).startTime shouldBe LocalTime.of(18, 0)
    }

    @Test
    fun `scrape leaves the start empty when the vernissage falls on another day`() {
        scrapeExhibition(exhibitionPage(vernissage = "Nov 05, 2026 18:00")).startTime.shouldBeNull()
        scrapeExhibition(exhibitionPage(vernissage = "Nov 06, 2025 18:00")).startTime.shouldBeNull()
    }

    @Test
    fun `scrape leaves the start empty when the Vernissage row has no time`() {
        scrapeExhibition(exhibitionPage(vernissage = "Nov 06, 2026")).startTime.shouldBeNull()
    }

    @Test
    fun `scrape ignores a Vernissage row on anything but an exhibition`() {
        scrapeExhibition(listedType = EventType.CONCERT.name).startTime.shouldBeNull()
        scrapeExhibition(listedType = null).startTime.shouldBeNull()
    }

    @Test
    fun `scrape keeps a time in the hero over the Vernissage row`() {
        val document = exhibitionPage().also { it.select("#pseudo-card .ct-dates li.infos")[1].text("19:30") }

        scrapeExhibition(document).startTime shouldBe LocalTime.of(19, 30)
    }

    @Test
    fun `scrape drops the band a DJ is billed with`() {
        val doc = fixtureDocument("urbanspree/urbanspree-detail-concert.html", concertUrl)
        doc.allElements.forEach { e -> e.textNodes().forEach { t -> t.text(t.text().replace("TWIN NOIR + HINFORT", "NAARI + DJ JONAS POPPE (OUM SHATT)")) } }
        scraper
            .scrape(doc, concertUrl)
            .shouldNotBeNull()
            .artists
            .map { it.name } shouldContainExactly listOf("NAARI", "DJ JONAS POPPE")
    }

    @Test
    fun `scrape bills a Klubnacht's acts from one bio per paragraph, and splits the house's co-brand (event 15276)`() {
        val url = "https://www.urbanspree.com/program/concerts/urban-spree-klubnacht-x-recess.html"
        val paragraphs =
            listOf(
                "URBAN SPREE KLUBNACHT x RECESS",
                "Urban Spree Klubnacht joins forces with Recess for a special night dedicated to underground electronic music.",
                "AIRSHPD is the live project of Italian multi-instrumentalist, producer and visual artist Jacopo Aluzzi. Founder of a label, he plays live.",
                "Katiusha, Berlin-based DJ and producer originally from London, is known for her eclectic approach.",
                "MXX, co-founder of Recess, is a Berlin-based producer, DJ and live modular artist.",
                "Superamas, Berlin-based DJ and producer, is also behind the Recess collective. Four different approaches, one shared space."
            ).joinToString("") { "<div><span>$it</span></div>" }
        val html =
            """
            <div id="pseudo-card"><h1 class="title">Urban Spree KLUBNACHT x RECESS</h1><span class="parent-name">Concerts</span>
            <ul class="ct-dates"><li class="infos">Nov 27, 2026</li><li class="infos">23:59</li></ul></div>
            <div class="ct-info"><div class="info-label">Promoter</div><div class="info-data">Urban Spree x Recess</div></div>
            <div class="rte tv-content">$paragraphs</div>
            """.trimIndent()

        val event = scraper.scrape(Jsoup.parse(html, url), url).shouldNotBeNull()

        event.artists.map { it.name to it.role } shouldContainExactly
            listOf("AIRSHPD" to ArtistRole.LIVE, "Katiusha" to ArtistRole.DJ, "MXX" to ArtistRole.DJ, "Superamas" to ArtistRole.DJ)
        event.promoters shouldContainExactly listOf("Urban Spree", "Recess")
    }

    @Test
    fun `scrape bills the acts of a LINEUP block instead of the night's title (event 15344)`() {
        val description =
            "KOROWA returns to Urban Spree. LINEUP UNHUMAN &amp; PETRA FLURR — LIVE Synthpunk Two forces collide. Unhuman joins Petra Flurr for a set. " +
                "MARTYRMACHINE (PL) — LIVE EBM Polish duo Martyrmachine bring body music.</p><p>&nbsp;</p>" +
                "<p>TOMO IN DER MÜHLEN (HR) — LIVE MODULAR + VISUALS Experimental For KOROWA, Tomo In der Mühlen plays. + DJ TBA"
        val event = scraper.scrape(detailPage("KOROWA — A Night of Live &amp; Dark Sounds", description), concertUrl).shouldNotBeNull()

        event.eventType shouldBe "CONCERT"
        event.artists.map { it.name to it.role } shouldContainExactly
            listOf("Unhuman", "Petra Flurr", "Martyrmachine", "Tomo In der Mühlen").map { it to ArtistRole.HEADLINER }
    }
}
