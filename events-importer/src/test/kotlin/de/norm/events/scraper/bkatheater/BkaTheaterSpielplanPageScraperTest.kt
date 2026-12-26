package de.norm.events.scraper.bkatheater

import de.norm.events.event.ArtistRole
import de.norm.events.genretag.normalizeGenre
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.fixtureDocument
import de.norm.events.scraper.isForChildren
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.shouldBe
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.net.URI
import java.time.LocalDate
import java.time.LocalTime

class BkaTheaterSpielplanPageScraperTest {
    private val scraper = BkaTheaterSpielplanPageScraper()
    private val url = "https://www.bka-theater.de/spielplan/"

    private val events by lazy {
        scraper.scrape(fixtureDocument("bkatheater/bkatheater-spielplan.html", url), url)
    }

    @Test
    fun `reads every performance but the dark evenings, and marks the children's shows`() {
        events shouldHaveSize 295
        events.filterNot { it.isForChildren } shouldHaveSize 244
        events.map { it.title } shouldNotContain "Keine Abendvorstellung"
        events.filter { it.title == "Platypus" }.all { it.isForChildren } shouldBe true
        events.map { it.sourceId }.distinct() shouldHaveSize events.size
        events.last().eventDate shouldBe LocalDate.of(2027, 11, 17)
    }

    @Test
    fun `reads one performance in full`() {
        val show = events.first { it.sourceId == "bka_theater:4218" }

        show.title shouldBe "Friedemann Weise: Satire suchen ein Zuhause"
        show.subtitle shouldBe null
        show.eventType shouldBe "COMEDY"
        show.typeIsFallback shouldBe false
        show.genre shouldBe "Comedy"
        show.eventDate shouldBe LocalDate.of(2026, 10, 16)
        show.startTime shouldBe LocalTime.of(20, 0)
        show.sourceUrl shouldBe "https://www.bka-theater.de/prg/462"
        show.ticketUrl shouldBe "https://bka-theater-webshop.comfortticket.de/de/veranstaltung/0d60aa6d-479d-4320-8251-af131be95f9c/4750"
        show.imageUrl shouldBe
            "https://www.bka-theater.de/bilder/cache/9faa3c73/friedemann-weise-satire-suchen-ein-zuhause-foto-marvin-ruppert-rgb-orig.jpg"
        show.pricePresale shouldBe BigDecimal("24.2")
        show.soldOut shouldBe false
        show.artists shouldContainExactly listOf(ScrapedArtist(name = "Friedemann Weise", titleDerived = true))
    }

    @Test
    fun `takes the shop price for the performances the JSON-LD lists, and a Platypus price from its ticket link`() {
        events.count { it.pricePresale != null && !it.isPlatypus() } shouldBe 30
        events.filter { it.isPlatypus() }.all { it.pricePresale != null } shouldBe true
        events.first { it.title == "Die große BKA Spendengala" }.pricePresale shouldBe BigDecimal("44")
    }

    @Test
    fun `reads a Platypus price from its ticket link and stores the link percent-encoded`() {
        val show = events.first { it.sourceId == "bka_theater:4374" }

        show.pricePresale shouldBe BigDecimal("10.00")
        show.ticketUrl shouldBe
            "https://platypus-theater.de/de/tickets/190?play=London%20Calling&date=10.11.2026%20-%2011:00%20Uhr&venue=BKA-Theater" +
            "&price_single=10.00%E2%82%AC&price_groups=&price_groups_discount=8.00%E2%82%AC&groups_from_brandenburg=9.00%E2%82%AC"
        events.mapNotNull { it.ticketUrl }.forEach { URI(it).toASCIIString() shouldBe it }
    }

    @Test
    fun `keeps the JSON-LD price over a Platypus ticket link`() {
        val jsonLd =
            """
            <script type="application/ld+json">
            [{"@type":"Event","name":"Platypus","startDate":"2026-12-01T09:15:00+01:00","offers":{"@type":"Offer","price":"12.50"}}]
            </script>
            """.trimIndent()

        platypusRow("price_single=10.00€", head = jsonLd).pricePresale shouldBe BigDecimal("12.50")
    }

    @Test
    fun `stores no price for a Platypus link without a usable price_single`() {
        platypusRow("price_groups=8.00€").pricePresale shouldBe null
        platypusRow("price_single=&price_groups=8.00€").pricePresale shouldBe null
        platypusRow("price_single=0.00€").pricePresale shouldBe null
        platypusRow("price_single=auf Anfrage").pricePresale shouldBe null
    }

    @Test
    fun `reads price_single only from a Platypus shop link`() {
        val show = platypusRow("price_single=10.00€", shop = "https://shop.example/de/tickets/190")

        show.pricePresale shouldBe null
        show.ticketUrl shouldBe "https://shop.example/de/tickets/190?play=London%20Calling&price_single=10.00%E2%82%AC"
    }

    @Test
    fun `reads the price behind an umlaut or an ampersand in the play title`() {
        val show = platypusRow("price_single=9.50€", play = "Märchen & Mythen")

        show.pricePresale shouldBe BigDecimal("9.50")
        show.ticketUrl shouldBe "https://platypus-theater.de/de/tickets/190?play=M%C3%A4rchen%20&%20Mythen&price_single=9.50%E2%82%AC"
        URI(show.ticketUrl!!).toASCIIString() shouldBe show.ticketUrl
    }

    private fun ScrapedEvent.isPlatypus(): Boolean = ticketUrl?.startsWith("https://platypus-theater.de/") == true

    private fun platypusRow(
        query: String,
        play: String = "London Calling",
        shop: String = "https://platypus-theater.de/de/tickets/190",
        head: String = ""
    ): ScrapedEvent {
        val row =
            """
            $head
            <div class="row bka-spielplan-row event-wrapper" data-pid="16" data-tid="4900">
              <span class="h5 event-date" data-eventdate="20261201">01.12.</span>
              <span class="event-time" data-eventtime="0915">09:15</span>
              <a class="bka-nodeco event-title" href="/prg/16?tid=4900"><h2>Platypus</h2></a>
              <a class="bka-spielplan-btn" title="Tickets verfügbar" href="$shop?play=$play&$query">Tickets</a>
            </div>
            """.trimIndent()
        return scraper.scrape(Jsoup.parse(row, url), url).single()
    }

    @Test
    fun `reads a red status dot as sold out`() {
        // The captured page's red dots all sit on children's shows.
        val row =
            """
            <div class="row bka-spielplan-row event-wrapper" data-pid="16" data-tid="4374">
              <span class="h5 event-date" data-eventdate="20261110">10.11.</span>
              <a href="https://example.org/tickets"><span title="Tickets Ausverkauft"><i class="bi bi-circle-fill bka-color-rot"></i></span>
              <span class="event-time" data-eventtime="2000">20:00</span></a>
              <a class="bka-nodeco event-title" href="/prg/16?tid=4374"><h2>Chaos Royal:</h2><h3>IMPROTANIA</h3></a>
            </div>
            """.trimIndent()

        val show = scraper.scrape(Jsoup.parse(row, url), url).single()

        show.soldOut shouldBe true
        events.filter { it.soldOut }.all { it.isForChildren } shouldBe true
    }

    @Test
    fun `splits a co-billed heading into its acts`() {
        val show = events.first { it.sourceId == "bka_theater:4384" }

        show.title shouldBe "Rachel Intervention & Yvonne Nightstand: Café Verklatscht"
        show.subtitle shouldBe null
        show.eventType shouldBe "SHOW"
        show.artists.map { it.name } shouldContainExactly listOf("Rachel Intervention", "Yvonne Nightstand")
    }

    @Test
    fun `keeps a pinned duo whole and still splits a two-act heading`() {
        val duo = events.first { it.sourceId == "bka_theater:4285" }
        duo.title shouldBe "Simon & Jan: Heiße Luft"
        duo.artists shouldContainExactly listOf(ScrapedArtist(name = "Simon & Jan", titleDerived = true))

        events.first { it.sourceId == "bka_theater:4595" }.artists.map { it.name } shouldContainExactly listOf("Jacky und Mahoni")
        events.first { it.sourceId == "bka_theater:4503" }.artists.map { it.name } shouldContainExactly listOf("Evers & Eichhorn")
        // The same heading shape bills two acts here (#1760).
        events.first { it.sourceId == "bka_theater:4206" }.artists.map { it.name } shouldContainExactly
            listOf("Tim Becker", "Zauberer Umeno")
    }

    // Events 16838, 16839 and 16840: the house calls the two "die beiden".
    @Test
    fun `keeps the duo Kaiser & Plain whole`() {
        val show = inlineRow("Kaiser & Plain:", "Grenzüberschreitung – Ein Heimatabend", "Comedy", "Musikkabarett")

        show.artists shouldContainExactly listOf(ScrapedArtist(name = "Kaiser & Plain", titleDerived = true))
    }

    // Event 16837.
    @Test
    fun `stores a Comicshow badge, which the genre normalizer drops`() {
        val show = inlineRow("Ralf König:", "ROY & AL - AUF DEM HUND GEKOMMEN", "Comicshow")

        show.genre shouldBe "Comicshow"
        normalizeGenre(show.genre).shouldBeEmpty()
    }

    // Event 16692.
    @Test
    fun `drops a bare Musik part from a badge, and keeps a Musik compound`() {
        inlineRow("C. Heiland:", "Wahre Schönheit kommt von außen", "Comedy", "Kabarett & Musik").genre shouldBe "Comedy, Kabarett"
        inlineRow("Ensemble:", "Abend", "Musik").genre shouldBe null
        inlineRow("Ensemble:", "Abend", "Neue Musik", "Musikkabarett & Lesung").genre shouldBe "Neue Musik, Musikkabarett & Lesung"
    }

    @Test
    fun `drops a row whose title or badge bills a market (event 17084)`() {
        inlineRows("Last minute Weihnachtsmarkt", "", "Weihnachtsmarkt").shouldBeEmpty()
        inlineRows("Geschenke für alle", "", "Weihnachtsmarkt").shouldBeEmpty()
        inlineRows("Marktschreier:", "Ein Abend", "Comedy") shouldHaveSize 1
    }

    private fun inlineRow(
        heading: String,
        programme: String,
        vararg badges: String
    ): ScrapedEvent = inlineRows(heading, programme, *badges).single()

    private fun inlineRows(
        heading: String,
        programme: String,
        vararg badges: String
    ): List<ScrapedEvent> {
        val badgeSpans = badges.joinToString("") { """<span class="badge bka-badge" data-badge="$it">$it</span>""" }
        val html =
            """
            <div class="bka-spielplan-row event-wrapper" data-pid="1" data-tid="9001">
            <span class="event-date" data-eventdate="20270505">05.05.</span><span class="event-time" data-eventtime="2000">20:00</span>
            <a class="event-title" href="/prg/1?tid=9001"><h2>$heading</h2><h3>$programme</h3></a>$badgeSpans
            </div>
            """.trimIndent()
        return scraper.scrape(Jsoup.parse(html, url), url)
    }

    @Test
    fun `bills the programme line of a house series`() {
        val concert = events.first { it.sourceId == "bka_theater:4397" }

        concert.title shouldBe "Unerhörte Musik: Duo Amoeba"
        concert.eventType shouldBe "CONCERT"
        concert.genre shouldBe "Zeitgenössisches Konzert"
        concert.artists.map { it.name } shouldContainExactly listOf("Duo Amoeba")
    }

    @Test
    fun `bills nobody for a production heading without a colon`() {
        val gala = events.first { it.title == "Die große BKA Spendengala" }

        gala.eventType shouldBe "SHOW"
        gala.artists.shouldBeEmpty()
    }

    @Test
    fun `keeps a guest note as the subtitle and leaves the broadcast badge out of the genre`() {
        val show = events.first { it.sourceId == "bka_theater:4361" }

        show.subtitle shouldBe "Talkgäst*in: Klaus Wowereit"
        show.genre shouldBe "Kochshow"
    }

    @Test
    fun `falls back to a show when no badge names the format`() {
        val slam = events.first { it.sourceId == "bka_theater:4455" }

        slam.typeIsFallback shouldBe true
        slam.eventType shouldBe "SHOW"
    }

    @Test
    fun `reads the clock a row prints without a shop link`() {
        val slam = events.first { it.sourceId == "bka_theater:4455" }

        slam.startTime shouldBe LocalTime.of(18, 0)
        slam.ticketUrl shouldBe null
        events.filter { it.startTime == null }.shouldBeEmpty()
    }

    @Test
    fun `prices a performance whose clock is plain text from the JSON-LD`() {
        // The day presale closes (tid 4764): the shop link leaves the row, the JSON-LD still lists the performance.
        val page =
            """
            <script type="application/ld+json">
            [{"@type":"Event","name":"Die Ades Zabel Company: Wenn Ediths Glocken läuten Vol. 23",
              "startDate":"2026-12-19T17:30:00+01:00","offers":{"@type":"Offer","price":"33.00"}}]
            </script>
            <div class="row bka-spielplan-row event-wrapper" data-pid="300" data-tid="4764">
              <div class="bka-spielplan-zeit"><span class="m-0 text-nowrap">Sa</span><span class="h5 m-0 text-nowrap event-date"
                data-eventdate="20261219">19.12.</span><span class="h6 text-nowrap">17:30</span></div>
              <a class="event-title" href="/prg/300?tid=4764"><h2>Die Ades Zabel Company:</h2><h3>Wenn Ediths Glocken läuten Vol. 23</h3></a>
            </div>
            """.trimIndent()

        val show = scraper.scrape(Jsoup.parse(page, url), url).single()

        show.startTime shouldBe LocalTime.of(17, 30)
        show.pricePresale shouldBe BigDecimal("33.00")
        show.ticketUrl shouldBe null
    }

    @Test
    fun `drops a presenting verb and an unnamed company from the acts`() {
        bkaActs("Bob Schneider präsentiert", "JUTTAS FUTSCHI FREIZEIT", "", "COMEDY").map { it.name } shouldContainExactly
            listOf("Bob Schneider")
        bkaActs("Denis Fischer und Band", "A Tribute to Johnny Cash", "", "CONCERT").map { it.name } shouldContainExactly
            listOf("Denis Fischer")
        bkaActs("INTERVENTION BERLIN", "Rachel Intervention & Friends", "", "SHOW").map { it.name } shouldContainExactly
            listOf("Rachel Intervention")
    }

    @Test
    fun `drops the series an act names after itself`() {
        // Event 17056: the heading bills the act's third programme series, the page credits Schwester Cordula.
        bkaActs("Schwester Cordula liebt Groschenromane", "Der Heimatroman", "", "COMEDY").map { it.name } shouldContainExactly
            listOf("Schwester Cordula")
    }

    @Test
    fun `splits a versus bill into both acts`() {
        bkaActs("Chaos Royal versus Die Gorillas", "Das theatrale Osterduell", "", "COMEDY").map { it.name } shouldContainExactly
            listOf("Chaos Royal", "Die Gorillas")
    }

    @Test
    fun `a party heading bills the DJs its programme line names`() {
        // #7377: the heading is the night's name, the programme line its DJs, one act.
        bkaActs("Die Party geht weiter", "DJ Team Daddy Disco und der Piefke", "", null).map { it.name to it.role } shouldContainExactly
            listOf("Daddy Disco und der Piefke" to ArtistRole.DJ)
    }

    @Test
    fun `bills nobody for a house series heading on its own`() {
        bkaActs(null, null, "Unerhörte Musik", "CONCERT").shouldBeEmpty()
        bkaActs(null, null, "LEOPOLD", "CONCERT").map { it.name } shouldContainExactly listOf("LEOPOLD")
    }

    @Test
    fun `maps the house formats to event types`() {
        bkaEventType(listOf("Improvisationstheater")) shouldBe "COMEDY"
        bkaEventType(listOf("Musikkabarett & Lesung")) shouldBe "COMEDY"
        bkaEventType(listOf("Polit-Talk")) shouldBe "READING"
        bkaEventType(listOf("Leseshow")) shouldBe "READING"
        bkaEventType(listOf("Neuköllnical")) shouldBe "SHOW"
        bkaEventType(listOf("Releasekonzert")) shouldBe "CONCERT"
        bkaEventType(listOf("Silvesterparty")) shouldBe "PARTY"
        bkaEventType(listOf("Eine Veranstaltung der DRK Kliniken Berlin")) shouldBe null
    }
}
