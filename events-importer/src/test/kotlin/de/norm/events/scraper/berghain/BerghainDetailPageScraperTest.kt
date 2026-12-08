package de.norm.events.scraper.berghain

import de.norm.events.event.EventType
import de.norm.events.scraper.fixtureDocument
import de.norm.events.scraper.fixtureText
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldStartWith
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime

/**
 * Unit tests for [BerghainDetailPageScraper], parsing saved event-detail snapshots:
 * a fully-populated club night (image, both prices, ticket link, description) and a
 * presale-sold-out night whose box office is still open.
 */
class BerghainDetailPageScraperTest {
    private companion object {
        const val URL = "https://www.berghain.berlin/de/event/82639/"
    }

    private val scraper = BerghainDetailPageScraper()

    @Test
    fun `reads the organiser line of a hired night as its promoter`() {
        // Aircraft at Kantine am Berghain, fetched 2026-09-30: "Eine Veranstaltung von Dynamite Konzerte".
        val url = "https://www.berghain.berlin/de/event/82605/"
        val event = scraper.scrape(fixtureDocument("berghain/berghain-detail-organiser.html", url), url)!!

        event.promoters shouldBe listOf("Dynamite Konzerte")
    }

    @Test
    fun `splits co-promoters in the organiser line and reads none on a club night`() {
        fun promotersOf(line: String): List<String> {
            val html =
                fixtureText("berghain/berghain-detail-organiser.html")
                    .replace("Eine Veranstaltung von <a href=\"https://dynamitekonzerte.com\">Dynamite Konzerte</a>", line)
            return scraper.scrape(Jsoup.parse(html, "https://www.berghain.berlin/de/event/1/"), "https://www.berghain.berlin/de/event/1/")!!.promoters
        }

        promotersOf("Eine Veranstaltung von Sumpfjungs") shouldBe listOf("Sumpfjungs")
        promotersOf("An event by Loft &amp; Trinity Music und Greyzone") shouldBe listOf("Loft", "Trinity Music", "Greyzone")
        // A capitalised "And" belongs to the name.
        promotersOf("Eine Veranstaltung von Now And Ever Music") shouldBe listOf("Now And Ever Music")
        val url = "https://www.berghain.berlin/de/event/80835/"
        scraper.scrape(fixtureDocument("berghain/berghain-detail-full.html", url), url)!!.promoters.shouldBeEmpty()
    }

    @Test
    fun `drops an organiser line that names a billed act or the title`() {
        // Moritz Simon Geist at Kantine am Berghain credits the night to himself (#4184). The fixture bills
        // Aircraft and Dima & Pasha, with no set times yet, so the acts come from the slots alone.
        fun promotersOf(
            line: String,
            title: String = "Aircraft"
        ): List<String> {
            val html =
                fixtureText("berghain/berghain-detail-organiser.html")
                    .replace("Eine Veranstaltung von <a href=\"https://dynamitekonzerte.com\">Dynamite Konzerte</a>", line)
                    .replace("  Aircraft\n</h1>", "  $title\n</h1>")
            val url = "https://www.berghain.berlin/de/event/1/"
            return scraper.scrape(Jsoup.parse(html, url), url)!!.promoters
        }

        // A billed act, also when the title differs, and in another case and spacing.
        promotersOf("Eine Veranstaltung von  AIRCRAFT ", title = "Aircraft Album Release") shouldBe emptyList()
        // The title, when no act carries its name.
        promotersOf("An event by nightshift   COLLECTIVE", title = "Nightshift Collective") shouldBe emptyList()
        val longTitle = "Moritz Simon Geist presents Robotic Techno and Sonic Machines Live"
        promotersOf("Eine Veranstaltung von ${longTitle.uppercase()}", title = longTitle) shouldBe emptyList()
        // Another company stays, and so does the co-promoter beside a billed act.
        promotersOf("Eine Veranstaltung von Dynamite Konzerte") shouldBe listOf("Dynamite Konzerte")
        promotersOf("Eine Veranstaltung von Aircraft und Dynamite Konzerte") shouldBe listOf("Dynamite Konzerte")
        promotersOf("Eine Veranstaltung von Gesellschaft für experimentelle elektronische Musik Berlin-Brandenburg") shouldBe
            listOf("Gesellschaft für experimentelle elektronische Musik Berlin-Brandenburg")
    }

    @Test
    fun `parses a fully-populated detail page`() {
        val url = "https://www.berghain.berlin/de/event/80835/"
        val event = scraper.scrape(fixtureDocument("berghain/berghain-detail-full.html", url), url)!!

        event.title shouldBe "BUTOH Batorū"
        event.eventDate shouldBe LocalDate.of(2026, 7, 16)
        event.doorsTime.shouldBeNull()
        event.startTime shouldBe LocalTime.of(21, 0)
        event.eventType shouldBe EventType.PARTY.name
        event.genre shouldBe "Techno"
        event.imageUrl!!.shouldStartWith("https://cdn.berghain.berlin/media/images/")
        event.pricePresale shouldBe BigDecimal("20.00")
        event.priceBoxOffice shouldBe BigDecimal("22.00")
        event.ticketUrl shouldBe "https://ticketingv2.berghain.de/event/butoh"
        event.soldOut shouldBe false
        event.sourceId shouldBe "berghain:80835"
        event.description!!.shouldContain("Butoh Batorū")
        // Each paragraph and line of the description is a line of its own (#4778).
        event.description.lines().size shouldBeGreaterThan 1
        // The venue's bold act names and italic labels stay (#5857).
        event.description shouldContain "holt **Butoh Batorū** die japanische Form"
        event.description shouldContain "Releases auf _Counterchange_ oder _Soma_,"
        // No running order published yet: no set times, and the overview's lineup stands alone.
        event.artists.shouldBeEmpty()
    }

    @Test
    fun `treats a presale-sold-out night with an open box office as not sold out`() {
        val url = "https://www.berghain.berlin/de/event/80784/"
        val event =
            scraper.scrape(fixtureDocument("berghain/berghain-detail-presale-soldout.html", url), url)!!

        event.title shouldBe "Sound Metaphors"
        event.eventDate shouldBe LocalDate.of(2026, 7, 17)
        event.startTime shouldBe LocalTime.of(22, 0)
        event.eventType shouldBe EventType.PARTY.name
        // A two-floor night joins both rooms' genres, in the detail page's floor order.
        event.genre shouldBe "House, Techno"
        // "Vorverkauf ausverkauft" → no presale price, but the box office is still available.
        event.pricePresale.shouldBeNull()
        event.priceBoxOffice shouldBe BigDecimal("30.00")
        event.ticketUrl.shouldBeNull()
        event.soldOut shouldBe false
        event.sourceId shouldBe "berghain:80784"
    }

    // The Kantine writes a cancellation into the heading; the persistence boundary reads it (#1493).
    @Test
    fun `stores a heading that ends in Abgesagt as a cancelled event under the bare name`() {
        val url = "https://www.berghain.berlin/de/event/82554/"
        val event = scraper.scrape(fixtureDocument("berghain/berghain-detail-cancelled.html", url), url)!!

        event.title shouldBe "Olga Myko - Abgesagt"
        event.eventDate shouldBe LocalDate.of(2026, 9, 16)
        val entity = event.toEventEntity(venueId = 1, venueSlug = "kantine-am-berghain", eventSourceId = 1)
        entity.status shouldBe "CANCELLED"
        entity.title shouldBe "Olga Myko"
        entity.slug shouldBe "2026-09-16-kantine-am-berghain-olga-myko"
    }

    @Test
    fun `keys a Kantine night with the Kantine source's prefix`() {
        val url = "https://www.berghain.berlin/de/event/82554/"
        val event = scraper.scrape(fixtureDocument("berghain/berghain-detail-cancelled.html", url), url)!!

        event.sourceId shouldBe "kantine_am_berghain:82554"
    }

    // The CMS prints a zero for a door price nobody set (#1589).
    @Test
    fun `drops a zero door price beside a paid presale instead of calling the night free`() {
        val event = scraper.scrape(Jsoup.parse(ticketPage("27,15€ via <a href=\"https://www.eventim.de/x\">Eventim</a>", "0,00€ Abendkasse"), URL), URL)!!

        event.pricePresale shouldBe BigDecimal("27.15")
        event.priceBoxOffice.shouldBeNull()
        event.ticketUrl shouldBe "https://www.eventim.de/x"
        event.toEventEntity(venueId = 1, venueSlug = "kantine-am-berghain", eventSourceId = 1).free shouldBe false
    }

    @Test
    fun `keeps a zero door price as a free night when no paid presale stands beside it`() {
        val event = scraper.scrape(Jsoup.parse(ticketPage("0,00€ Abendkasse"), URL), URL)!!

        event.pricePresale.shouldBeNull()
        event.priceBoxOffice shouldBe BigDecimal("0.00")
        event.toEventEntity(venueId = 1, venueSlug = "kantine-am-berghain", eventSourceId = 1).free shouldBe true
    }

    /** A minimal detail page in the venue's markup, with one `<p>` per ticket line. */
    private fun ticketPage(vararg lines: String): String =
        """
        <html><body><main>
          <h1>The Paris Match</h1>
          <p><span class="font-bold">03.11.2026</span> Beginn 20:00</p>
          <div class="mt-1"><h2>Tickets</h2>${lines.joinToString("") { "<p>$it</p>" }}</div>
        </main></body></html>
        """.trimIndent()

    @Test
    fun `sets a blank line between the description blocks (event 17182)`() {
        val url = "https://www.berghain.berlin/de/event/82218/"
        val html =
            """
            <html><body><main>
              <h1>CTM 2027: Spatial Radiants</h1>
              <p><span class="font-bold">29.01.2027</span> Beginn 21:00</p>
              <div class="rich-text"><p>Die Nacht bringt Raumklang auf die Anlage.</p></div>
              <div class="rich-text"><p>Einlass ab 18 Jahren | Bitte respektiert das Foto- und Videoverbot</p></div>
              <div class="rich-text"><p>Eine Veranstaltung von <a href="https://www.ctm-festival.de">CTM</a>.</p></div>
            </main></body></html>
            """.trimIndent()

        scraper.scrape(Jsoup.parse(html, url), url)!!.description shouldBe
            "Die Nacht bringt Raumklang auf die Anlage.\n\nEinlass ab 18 Jahren | Bitte respektiert das Foto- und Videoverbot\n\nEine Veranstaltung von CTM."
    }

    @Test
    fun `returns null for a page without the main container`() {
        val url = "https://www.berghain.berlin/de/event/1/"
        scraper.scrape(Jsoup.parse("<html><body><p>no main</p></body></html>", url), url).shouldBeNull()
    }

    @Test
    fun `reads the running order's set times per floor, once the venue has published them`() {
        val url = "https://www.berghain.berlin/de/event/80744/"
        val event = scraper.scrape(fixtureDocument("berghain/berghain-detail-running-order.html", url), url)!!

        // 15 slots on three floors; one of them a back-to-back of two DJs.
        event.artists shouldHaveSize 16
        event.artists.map { it.stage }.distinct() shouldBe listOf("Berghain", "Panorama Bar", "Garten")

        val opener = event.artists.first()
        opener.name shouldBe "Joline Scheffler"
        opener.setStart shouldBe Instant.parse("2026-09-26T21:59:00Z")
        opener.setEnd shouldBe Instant.parse("2026-09-27T02:30:00Z")

        // The `Live` marker and the label span nested in the name span are not part of the name.
        event.artists.first { it.setStart == Instant.parse("2026-09-27T02:30:00Z") && it.stage == "Berghain" }.name shouldBe "Colin Benders"

        val b2b = event.artists.filter { it.setStart == Instant.parse("2026-09-27T23:00:00Z") }
        b2b.map { it.name } shouldBe listOf("nd_baumecker", "Jorkes")
        b2b.map { it.setEnd }.distinct() shouldBe listOf(Instant.parse("2026-09-28T03:00:00Z"))
    }

    @Test
    fun `splits an upper-case B2B slot and keeps each act's own set`() {
        val url = "https://www.berghain.berlin/de/event/80845/"
        val event = scraper.scrape(fixtureDocument("berghain/berghain-detail-running-order-b2b.html", url), url)!!

        event.artists.map { it.name } shouldBe listOf("KĀ", "Egregore", "Jolly", "Ninon", "Agata", "Cunt Remember")
        // The later DJ of each `b2b` plays with the one before it (#5753).
        event.artists.filter { it.b2bWithPrevious }.map { it.name } shouldBe listOf("Jolly", "Cunt Remember")
        event.artists.map { it.stage }.distinct() shouldBe listOf("Säule")
        event.artists.first { it.name == "Jolly" }.setStart shouldBe Instant.parse("2026-09-24T21:30:00Z")
    }

    // The four slots of event 81811, with the set times the venue adds nearer the night (#4506).
    @Test
    fun `a quoted programme item in the running order bills no act`() {
        val slots =
            listOf(
                """Another Nguyen <span data-set-item-live class="uppercase">Live </span>""",
                """Thérèse <span data-set-item-live class="uppercase">Live </span>""",
                """"The sense of fashion" <span class="font-normal lowercase">fashion market</span>""",
                """"Where are the asiandescent artists in the western music industry?" <span class="font-normal lowercase">talk</span>"""
            ).joinToString("") {
                """<li data-set-item data-set-item-start="2026-11-18T20:00:00+01:00" data-set-item-end="2026-11-18T21:00:00+01:00">
                  <div class="running-order-set__info"><span class="font-bold">$it</span></div></li>"""
            }
        val html =
            """
            <html><body><main>
              <p>Mittwoch <span class="font-bold">18.11.2026</span> tür 19:00 beginn 20:00</p>
              <h2>Kantine am Berghain</h2>
              <h1>Thérèse</h1>
              <div data-set-floor="0"><ul>$slots</ul></div>
            </main></body></html>
            """.trimIndent()
        val url = "https://www.berghain.berlin/de/event/81811/"
        val event = scraper.scrape(Jsoup.parse(html, url), url)!!

        event.artists.map { it.name } shouldBe listOf("Another Nguyen", "Thérèse")
    }

    // Flowgeist at Kantine am Berghain, event 82079, fetched 2026-11-15 (#5088).
    @Test
    fun `a slot labelled visuals is a credit, before the venue publishes the set times`() {
        val url = "https://www.berghain.berlin/de/event/82079/"
        val event = scraper.scrape(fixtureDocument("berghain/berghain-detail-visuals-credit.html", url), url)!!

        // The four slots carry no set times yet, so the running order bills nobody and the credit still counts.
        event.artists.shouldBeEmpty()
        event.nonActCredits shouldBe setOf("4C & Stefano Canavese")
    }

    @Test
    fun `only the label span makes a credit, so an act called Visuals stays billed`() {
        fun slot(
            name: String,
            label: String? = null
        ): String {
            val labelSpan = label?.let { """<span class="font-normal text-sm md:text-md lowercase">$it</span>""" }.orEmpty()
            return """<li data-set-item data-set-item-start="2026-11-18T20:00:00+01:00">
                <div class="running-order-set__info"><span class="font-bold">$name $labelSpan</span></div></li>"""
        }
        val longName = "The Very Long Name Of A Light Design Collective From Leipzig And Friends"
        val slots =
            listOf(
                slot("Visuals"),
                slot("Lightshow Orchestra", "Ostgut Ton"),
                slot("Rashad Becker", "live"),
                slot("Bad Light", " VJ "),
                slot(longName, "Lights"),
                slot("Lumen", "lightshow")
            ).joinToString("")
        val html =
            """
            <html><body><main>
              <p>Mittwoch <span class="font-bold">18.11.2026</span> beginn 20:00</p>
              <h2>Kantine am Berghain</h2>
              <h1>Visuals</h1>
              <div data-set-floor="0"><ul>$slots</ul></div>
            </main></body></html>
            """.trimIndent()
        val url = "https://www.berghain.berlin/de/event/1/"
        val event = scraper.scrape(Jsoup.parse(html, url), url)!!

        event.artists.map { it.name } shouldBe listOf("Visuals", "Lightshow Orchestra", "Rashad Becker")
        event.nonActCredits shouldBe setOf("Bad Light", longName, "Lumen")
    }
}
