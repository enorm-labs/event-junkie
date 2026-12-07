package de.norm.events.scraper.saalchen

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import de.norm.events.event.ArtistRole
import de.norm.events.event.EventType
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.kotest.matchers.string.shouldStartWith
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalTime

/**
 * Unit tests for [SaalchenOverviewPageScraper].
 *
 * Parses a static snapshot of the Holzmarkt site's shared `/kalender` page for deterministic,
 * offline-safe testing without HTTP fetching. The fixture keeps every row, including the other
 * Holzmarkt locations, so the venue filter is exercised on real data.
 */
class SaalchenOverviewPageScraperTest {
    private val scraper = SaalchenOverviewPageScraper()
    private val baseUrl = "https://www.holzmarkt.com/kalender"

    private val events: List<ScrapedEvent> by lazy { scrapeFixture("saalchen-kalender.html") }

    private fun scrapeFixture(name: String): List<ScrapedEvent> = scraper.scrape(fixtureDocument("saalchen/$name", baseUrl), baseUrl)

    /** One synthetic Säälchen row with the given AddToCalendar start and description. */
    private fun rowWithNotice(
        notice: String,
        atcDateStart: String = "2026-11-14 19:00:00"
    ): ScrapedEvent? {
        val escaped =
            notice
                .replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
        val html =
            """
            <div class="views-row"><article class="node-event">
              <h2><a href="/veranstaltung/probe"><span>Probe</span></a></h2>
              <span class="location">Säälchen</span>
              <var class="atc_date_start">$atcDateStart</var>
              <var class="atc_description">$escaped</var>
            </article></div>
            """.trimIndent()
        return scraper.scrape(Jsoup.parse(html, baseUrl), baseUrl).singleOrNull()
    }

    /** One synthetic Säälchen row whose title links [href], or has no `href` at all when it is `null`. */
    private fun rowLinking(
        href: String?,
        title: String
    ): ScrapedEvent? {
        val anchor = href?.let { "<a href=\"$it\">" } ?: "<a>"
        val html =
            """
            <div class="views-row"><article class="node-event">
              <h2>$anchor<span>$title</span></a></h2>
              <span class="location">Säälchen</span>
              <var class="atc_date_start">2026-11-14 19:00:00</var>
            </article></div>
            """.trimIndent()
        return scraper.scrape(Jsoup.parse(html, baseUrl), baseUrl).singleOrNull()
    }

    /** Runs [block] and returns its result beside the `WARN` lines the scraper logged. */
    private fun <T> withScraperWarnings(block: () -> T): Pair<T, List<ILoggingEvent>> {
        val logger = LoggerFactory.getLogger(SaalchenOverviewPageScraper::class.java) as Logger
        val appender = ListAppender<ILoggingEvent>().apply { start() }
        logger.addAppender(appender)
        return try {
            block() to appender.list.filter { it.level == Level.WARN }
        } finally {
            logger.detachAppender(appender)
            appender.stop()
        }
    }

    private fun event(sourceId: String): ScrapedEvent = events.first { it.sourceId == sourceId }

    @Test
    fun `keeps only the rows staged at this venue`() {
        // The calendar carries 15 rows across Säälchen, Holzmarkt 25 and the Marktplatz.
        events shouldHaveSize 11
        events.any { it.title == "Jimmy Sax" } shouldBe true
        events.none { it.title.contains("FLOHMARKT") } shouldBe true
        events.none { it.title.contains("BREAKFAST") } shouldBe true
    }

    @Test
    fun `drops the emoji frame from the title and bills the acts under the Live and DJs headings`() {
        // Event 3771 as the calendar printed it on 2026-10-30, the prose trimmed after the line-up.
        val html =
            """
            <div class="views-row"><article class="node-event">
              <h2><a href="/veranstaltung/cumbia-fest-berlin-dia-de-los-muertos-1"><span>🖤 ☠️ 🌼 CUMBIA FEST BERLIN - DÍA DE LOS MUERTOS 🌼 ☠️ 🖤</span></a></h2>
              <div class="event-category"><a href="/kalender/party">Party</a></div>
              <span class="location">Säälchen</span>
              <var class="atc_date_start">2026-10-30 20:00:00</var>
              <div class="body-content"><div><p><strong>Datum: </strong>30.10.2026<br><strong>Beginn:</strong> 21:00<br><br><br>
              <strong>Live: &nbsp;</strong><br>❤️‍🔥 KUMBIA BORUKA (Mexiko/Frankreich)&nbsp;<br>❤️‍🔥 iLLBiLLY HiTEC ft. Longfingah (Berlin)&nbsp;<br><br>
              <strong>DJs:&nbsp;</strong><br>❤️‍🔥 Anacaona, Selektor Bony, Don Eule &amp; Dr. Calavera<br><br>
              Auch dieses Jahr feiern wir in Berlin wieder das Cumbia Fest.</p></div></div>
            </article></div>
            """.trimIndent()
        val cumbia = scraper.scrape(Jsoup.parse(html, baseUrl), baseUrl).single()

        cumbia.title shouldBe "CUMBIA FEST BERLIN - DÍA DE LOS MUERTOS"
        cumbia.eventType shouldBe EventType.PARTY.name
        cumbia.artists.map { it.name to it.role } shouldContainExactly
            listOf(
                "KUMBIA BORUKA" to ArtistRole.LIVE,
                "iLLBiLLY HiTEC" to ArtistRole.LIVE,
                "Longfingah" to ArtistRole.LIVE,
                "Anacaona" to ArtistRole.DJ,
                "Selektor Bony" to ArtistRole.DJ,
                "Don Eule" to ArtistRole.DJ,
                "Dr. Calavera" to ArtistRole.DJ
            )
        // `iLLBiLLY HiTEC ft. Longfingah` is one row (#6131); the emoji bullets and the commas start rows of their own.
        cumbia.artists.filter { it.featuredWithPrevious }.map { it.name } shouldContainExactly listOf("Longfingah")
    }

    @Test
    fun `bills the act without the numbered work after the dash`() {
        // Stored as `Stegreif Orchester – freeEroica #1` and `#2` until V167 (#3415).
        event("saalchen:stegreif-orchester-freeeroica-1").artists.map { it.name } shouldContainExactly listOf("Stegreif Orchester")
        event("saalchen:stegreif-orchester-freeeroica-2").artists.map { it.name } shouldContainExactly listOf("Stegreif Orchester")
        saalchenActs("Jimmy Sax") shouldBe "Jimmy Sax"
        saalchenActs("frytz - TOUR 2026") shouldBe "frytz - TOUR 2026"
    }

    @Test
    fun `maps a fully populated row`() {
        val frytz = event("saalchen:frytz-tour-2026")
        frytz.title shouldBe "frytz - TOUR 2026"
        frytz.eventType shouldBe EventType.CONCERT.name
        frytz.eventDate shouldBe LocalDate.of(2026, 11, 27)
        frytz.doorsTime shouldBe LocalTime.of(19, 0)
        frytz.startTime shouldBe LocalTime.of(20, 0)
        frytz.pricePresale shouldBe BigDecimal("36.95")
        frytz.priceNote shouldBe "36,95€"
        // `.event-category` is a staging format, so it types the event but is not stored as a genre.
        frytz.genre shouldBe null
        frytz.sourceUrl shouldBe "https://www.holzmarkt.com/veranstaltung/frytz-tour-2026"
        frytz.ticketUrl!! shouldStartWith "https://landstreicher-konzerte.de/"
        frytz.imageUrl!! shouldStartWith "https://www.holzmarkt.com/sites/default/files/"
        frytz.artists.map { it.name } shouldBe listOf("frytz")
    }

    @Test
    fun `converts the UTC calendar timestamp to the Berlin date`() {
        // atc_date_start is 2026-11-14 19:00:00 UTC, i.e. 20:00 Berlin on the 14th.
        event("saalchen:voodoo-juergens-und-die-ansa-panier-live").eventDate shouldBe LocalDate.of(2026, 11, 14)
    }

    @Test
    fun `keeps the calendar date without a warning when the labelled Datum agrees`() {
        // frytz labels `Datum: 27.11.2026`, and its widget starts 2026-11-27 19:00:00 UTC.
        val (scraped, warnings) = withScraperWarnings { scrapeFixture("saalchen-kalender.html") }
        scraped.single { it.sourceId == "saalchen:frytz-tour-2026" }.eventDate shouldBe LocalDate.of(2026, 11, 27)
        warnings.none { it.formattedMessage.contains("atc_date_start") } shouldBe true
    }

    @Test
    fun `takes the labelled Datum over a disagreeing calendar date and warns`() {
        // The live JOBIM100 row: the widget starts 2026-11-19 18:00:00 UTC, the notice says `Datum: 23.11.2026` (#3621).
        val (scraped, warnings) = withScraperWarnings { scrapeFixture("saalchen-jobim100-row.html") }
        scraped.single().eventDate shouldBe LocalDate.of(2026, 11, 23)
        val warning = warnings.single().formattedMessage
        warning shouldContain "jobim100"
        warning shouldContain "2026-11-23"
        warning shouldContain "2026-11-19"
    }

    @Test
    fun `reads a labelled Datum with a two-digit year`() {
        val (scraped, warnings) =
            withScraperWarnings { rowWithNotice("<p>Datum: 10.03.27<br>Einlass: 19:00</p>", atcDateStart = "2027-03-08 18:00:00") }
        scraped.shouldNotBeNull().eventDate shouldBe LocalDate.of(2027, 3, 10)
        warnings shouldHaveSize 1
    }

    @Test
    fun `keeps the calendar date when the Datum line is missing or not a dotted date`() {
        val (scraped, warnings) =
            withScraperWarnings {
                listOf(
                    "<p>Einlass: 19:00<br>Beginn: 20:00</p>",
                    "<p>Datum: 19.-20. September 2026<br>Einlass: 19:00</p>",
                    "<p>Datum: October 5, 2026<br>Einlass: 19:00</p>"
                ).map { rowWithNotice(it).shouldNotBeNull().eventDate }
            }
        scraped shouldContainExactly List(3) { LocalDate.of(2026, 11, 14) }
        warnings.shouldBeEmpty()
    }

    @Test
    fun `prefers the labelled prose over the venue's inconsistent time field`() {
        // The ".doors" span reads 20:00 here, but the notice labels Einlass 19 Uhr / Beginn 20 Uhr.
        val voodoo = event("saalchen:voodoo-juergens-und-die-ansa-panier-live")
        voodoo.doorsTime shouldBe LocalTime.of(19, 0)
        voodoo.startTime shouldBe LocalTime.of(20, 0)
    }

    @Test
    fun `reads a bare-hour time spelling`() {
        // "Einlass: 19 Uhr" / "Beginn: 20 Uhr" — no minutes given.
        event("saalchen:voodoo-juergens-und-die-ansa-panier-live").doorsTime shouldBe LocalTime.of(19, 0)
    }

    @Test
    fun `ignores a parenthetical aside after the start time`() {
        // "Beginn: 18:00 Uhr (Beginn der Vorentscheidung um 15:30 Uhr)".
        val mainEvent = event("saalchen:main-event-4-floor-2026-whacking-festival")
        mainEvent.startTime shouldBe LocalTime.of(18, 0)
        mainEvent.doorsTime shouldBe LocalTime.of(17, 30)
    }

    @Test
    fun `converts a single price and keeps the venue's wording`() {
        val jimmySax = event("saalchen:jimmy-sax")
        // "€40 + fees" — the amount precedes the euro sign here.
        jimmySax.pricePresale shouldBe BigDecimal("40")
        jimmySax.priceNote shouldBe "€40 + fees"
    }

    @Test
    fun `refuses to guess a number from a tiered price`() {
        // "15€ ermäßigt … 25€ Normalpreis 35€ Förderticket" — taking the first would store the
        // concession price as the ticket price, so only the note is kept.
        val stegreif = event("saalchen:stegreif-orchester-freeeroica-1")
        stegreif.pricePresale.shouldBeNull()
        stegreif.priceNote!! shouldContain "Normalpreis"
    }

    @Test
    fun `stores the lowest tier of a sale-phase tariff and keeps the line as the note`() {
        // Event 3771's Eintritt line on 2026-10-30 (#4269).
        val cumbia = rowWithNotice("<p>Eintritt: Early Bird: 15€, Reguläres Ticket: 27,50€</p>").shouldNotBeNull()

        cumbia.pricePresale shouldBe BigDecimal("15")
        cumbia.priceNote shouldBe "Early Bird: 15€, Reguläres Ticket: 27,50€"
    }

    @Test
    fun `reads the Eintritt line by its shape`() {
        parseSinglePrice("Early Bird 25€ / Standard 30€ / Last Call 35€") shouldBe BigDecimal("25")
        parseSinglePrice("VVK: 18,50 € / Regulär: 22 €") shouldBe BigDecimal("18.50")
        // A concession label on the line keeps the sale-phase rule out, so the cheapest tier is not taken for the price.
        parseSinglePrice("Early Bird: 10€ ermäßigt, Reguläres Ticket: 20€").shouldBeNull()
        parseSinglePrice("Regulär: 25€ / Soli: 35€").shouldBeNull()
        // An amount without its own sale-phase label is not a tier of the tariff.
        parseSinglePrice("Early Bird: 15€, 25€ an der Tür").shouldBeNull()
        parseSinglePrice("17,00 €") shouldBe BigDecimal("17.00")
        parseSinglePrice("30,00") shouldBe BigDecimal("30.00")
        parseSinglePrice("Early Bird 15, Regulär 20").shouldBeNull()
        parseSinglePrice("frei").shouldBeNull()
        parseSinglePrice("Eintritt frei").shouldBeNull()
    }

    @Test
    fun `types an event from the venue category and falls back to the title`() {
        event("saalchen:jimmy-sax").eventType shouldBe EventType.CONCERT.name
        // "Kunst & Kultur" is not a known category, so the title decides: this one is a party.
        event("saalchen:opening-party-4-floor-2026-whacking-festival").eventType shouldBe EventType.PARTY.name
    }

    @Test
    fun `reads the description from the rendered body, without the metadata lines`() {
        // Every row renders its prose in `.body-content`; the AddToCalendar copy is cut short (#1647).
        events.forEach { it.description.shouldNotBeNull() }
        val prose = event("saalchen:frytz-tour-2026").description.shouldNotBeNull()
        prose shouldNotContain "Einlass:"
        prose shouldNotContain "Eintritt:"
        prose.length shouldBeGreaterThan 200
    }

    @Test
    fun `reads the festival's end time, day price and line-up sentence`() {
        // One `<p>` block states `Ende: 22:00` and `Eintritt: Tagesticket: 13 € / 2-Tagesticket: 20 €`,
        // and the prose names the four acts after `mit:` (#1584).
        val festival = events.single { it.sourceId.contains("k-indie") }
        festival.doorsTime shouldBe LocalTime.of(18, 0)
        festival.startTime shouldBe LocalTime.of(19, 0)
        festival.endTime shouldBe LocalTime.of(22, 0)
        festival.endDate shouldBe festival.eventDate
        festival.pricePresale shouldBe BigDecimal("13")
        festival.priceNote shouldBe "Tagesticket: 13 € / 2-Tagesticket: 20 €"
        festival.artists.map { it.name } shouldBe listOf("Catch The Young", "Bongjeingan", "kimseungjoo", "Chang Kiha")
        festival.description!! shouldContain "Musik verbindet"
    }

    @Test
    fun `bills the act an anniversary title quotes`() {
        // `10 Jahre "The Big Brassers" – Jubiläumskonzert & Party`: the quotes mark the act (#1905).
        val jubilee = event("saalchen:10-jahre-big-brassers-jubilaeumskonzert-party")
        jubilee.eventType shouldBe EventType.CONCERT.name
        jubilee.artists.map { it.name } shouldBe listOf("The Big Brassers")
    }

    @Test
    fun `reads the notice block even when the venue leaves it unwrapped`() {
        // Jimmy Sax's description is not wrapped in a paragraph at all, so a <p>-scoped lookup
        // would find no times or price for it.
        val jimmySax = event("saalchen:jimmy-sax")
        jimmySax.doorsTime shouldBe LocalTime.of(19, 30)
        jimmySax.startTime shouldBe LocalTime.of(20, 30)
    }

    @Test
    fun `takes the ticket link from a bare anchor line in the notice when the row has no button`() {
        // `Eintritt: 28€ + fees<br><a href="https://www.eventim.de/…">Tickets</a>` (#2792).
        val girli = event("saalchen:girli")
        girli.ticketUrl shouldBe
            "https://www.eventim.de/noapp/event/girli-saeaelchen-21624719/" +
            "?affiliate=SZ3&utm_campaign=SzeneTickets+GmbH&utm_source=SZ3&utm_medium=dp"
        // The bare `Tickets` anchor line is metadata, not prose; the Facebook link under it is not a shop.
        girli.description!!.lines().none { it.trim().equals("Tickets", ignoreCase = true) } shouldBe true
    }

    @Test
    fun `takes the ticket link from a labelled notice line, shortener kept as published`() {
        // `<strong>Tickets:</strong> <a href="https://short-url.cc/1D9pB">…</a>` (#2792).
        event("saalchen:lyapis-trubetskoy-best-new-songs").ticketUrl shouldBe "https://short-url.cc/1D9pB"
    }

    @Test
    fun `ignores links outside the notice's Tickets line and relative ticket links`() {
        rowWithNotice("<p>Einlass: 19:00<br>Facebook:<br><a href=\"https://www.facebook.com/x\">Facebook</a></p>")
            .shouldNotBeNull()
            .ticketUrl
            .shouldBeNull()
        rowWithNotice("<p>Einlass: 19:00<br>Tickets: <a href=\"/shop\">Shop</a></p>").shouldNotBeNull().ticketUrl.shouldBeNull()
    }

    @Test
    fun `keys every fixture row on its event page slug`() {
        events.map { it.sourceId } shouldContainExactlyInAnyOrder
            listOf(
                "saalchen:opening-party-4-floor-2026-whacking-festival",
                "saalchen:main-event-4-floor-2026-whacking-festival",
                "saalchen:stegreif-orchester-freeeroica-1",
                "saalchen:stegreif-orchester-freeeroica-2",
                "saalchen:10-jahre-big-brassers-jubilaeumskonzert-party",
                "saalchen:jimmy-sax",
                "saalchen:voodoo-juergens-und-die-ansa-panier-live",
                "saalchen:frytz-tour-2026",
                "saalchen:girli",
                "saalchen:lyapis-trubetskoy-best-new-songs",
                "saalchen:k-indie-festival-2026-no-borders-just-rocklag"
            )
        events.forEach { it.sourceUrl shouldBe "https://www.holzmarkt.com/veranstaltung/${it.sourceId.removePrefix("saalchen:")}" }
    }

    @Test
    fun `keeps the calendar as the link of a row that links a programme PDF and keys it on date and title`() {
        val a7s = rowLinking("/sites/default/files/2026-11/heissa_holzmarkt26_programm-komprimiert.pdf", "A7S").shouldNotBeNull()

        a7s.sourceUrl shouldBe baseUrl
        a7s.sourceId shouldBe "saalchen:2026-11-14-a7s"
    }

    @Test
    fun `treats a link to another site as no event page, even under a veranstaltung path`() {
        rowLinking("https://tickets.example.de/veranstaltung/a7s", "A7S").shouldNotBeNull().apply {
            sourceUrl shouldBe baseUrl
            sourceId shouldBe "saalchen:2026-11-14-a7s"
        }
        rowLinking("https://holzmarkt.com/veranstaltung/a7s", "A7S").shouldNotBeNull().sourceId shouldBe "saalchen:a7s"
    }

    @Test
    fun `slugs an off-site row's umlauts and punctuation into its key`() {
        rowLinking("/sites/default/files/heissa.pdf", "Heißa! Holzmarkt – Jürgens & Ölfass (Ü30)").shouldNotBeNull().sourceId shouldBe
            "saalchen:2026-11-14-heissa-holzmarkt-jurgens-olfass-u30"
    }

    @Test
    fun `keeps two off-site rows on one day apart by their titles`() {
        val ids = listOf("A7S", "Heissa Warm-up").map { rowLinking("/sites/default/files/heissa.pdf", it).shouldNotBeNull().sourceId }

        ids shouldContainExactly listOf("saalchen:2026-11-14-a7s", "saalchen:2026-11-14-heissa-warm-up")
    }

    @Test
    fun `skips a row whose title links nothing`() {
        rowLinking(href = null, title = "A7S").shouldBeNull()
    }

    @Test
    fun `returns an empty list for a calendar with no rows at this venue`() {
        val document = Jsoup.parse("<html><body><div class='view-content'></div></body></html>", baseUrl)
        scraper.scrape(document, baseUrl).shouldBeEmpty()
    }
}
