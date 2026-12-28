package de.norm.events.scraper.soda

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import de.norm.events.event.ArtistRole
import de.norm.events.event.EventType
import de.norm.events.scraper.LogFields
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldStartWith
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalTime

/**
 * Uses real detail-page snapshots covering the three pricing shapes the venue renders: a
 * paid night sold both online and at the door, an open air sold online only (no
 * "Abendkasse verfügbar" badge), and a free resident night (0 € admission, no ticket
 * shop). Sold-out and title-fallback handling are exercised with minimal inline pages,
 * neither of which the venue was showing when the snapshots were taken. The `-span` snapshots
 * carry the newer info-box markup (`span.title` for `h4.title`); the parser reads both.
 */
class SodaDetailPageScraperTest {
    private val scraper = SodaDetailPageScraper()

    private fun parse(
        fixture: String,
        url: String
    ): ScrapedEvent? = scraper.scrape(fixtureDocument("soda/$fixture", url), url)

    private fun parseHtml(
        html: String,
        url: String = "https://www.soda-berlin.de/de/events/inline"
    ): ScrapedEvent? = scraper.scrape(Jsoup.parse(html, url), url)

    @Test
    fun `parses all detail fields for a night sold online and at the door`() {
        val url = "https://www.soda-berlin.de/de/events/famous-friday-31-07-2026"
        val event = parse("soda-detail-famous-friday.html", url).shouldNotBeNull()

        event.title shouldBe "Famous Friday"
        event.eventType shouldBe "PARTY"
        event.eventDate shouldBe LocalDate.of(2026, 7, 31)
        event.startTime shouldBe LocalTime.of(22, 0)
        // The "Einlass" box states an age limit ("Ab 18"), not a doors time.
        event.doorsTime.shouldBeNull()
        event.status shouldBe "SCHEDULED"
        event.soldOut shouldBe false
        event.free shouldBe false
        event.sourceUrl shouldBe url
        event.sourceId shouldBe "soda:famous-friday-31-07-2026"
        event.ticketUrl shouldBe "https://www.soda-berlin.de/de/events/famous-friday-31-07-2026#tickets"
        event.imageUrl shouldBe "https://soda.disco2app.com/media/events/828/image/23623"
        // The "Eintritt" box is the venue's price for both slots; the shop's fee-inclusive offer
        // stays out of the columns and in the note (#1583).
        event.pricePresale shouldBe BigDecimal("15")
        event.priceBoxOffice shouldBe BigDecimal("15")
        event.priceNote shouldBe "online 15,43 € inkl. Gebühren"
        // The full blurb comes from the markup, not the truncated JSON-LD description.
        event.description.shouldNotBeNull() shouldStartWith "🔥 Achtung Ladies & Gentlemen:"
        event.description.shouldNotBeNull() shouldContain "Booking"
        // A double `<br>` is a paragraph, as the page shows it (event 18595).
        event.description.shouldNotBeNull() shouldContain "it’s calling FAMOUS NIGHT! ✨\n\nEuer FRIDAY NIGHT"
        // The JSON-LD performer is the placeholder "Unbekannt"; the blurb's Booking block names the DJs.
        event.artists.map { Triple(it.name, it.role, it.stage) } shouldBe
            listOf(
                Triple("DJ SK99", ArtistRole.DJ, "Urban Dance"),
                Triple("DJ R'n'P", ArtistRole.DJ, "Urban Dance"),
                Triple("DJ Little a", ArtistRole.DJ, "R'n'B // live Videomixing"),
                Triple("DJ Junior", ArtistRole.DJ, "R'n'B // live Videomixing"),
                Triple("DJ Chris B", ArtistRole.DJ, "Crossover"),
                Triple("Kai Breest", ArtistRole.DJ, "Crossover"),
                Triple("DJ Guess", ArtistRole.DJ, "Millennium"),
                Triple("DJ Track", ArtistRole.DJ, "Millennium")
            )
        event.promoters.shouldBeEmpty()
    }

    @Test
    fun `a night sold online and at the door survives the persistence boundary with the door no dearer than presale`() {
        val url = "https://www.soda-berlin.de/de/events/famous-friday-31-07-2026"
        val entity = parse("soda-detail-famous-friday.html", url).shouldNotBeNull().toEventEntity(venueId = 1L, venueSlug = "soda", eventSourceId = 1L)

        entity.pricePresale shouldBe BigDecimal("15.00")
        entity.priceBoxOffice shouldBe BigDecimal("15.00")
        entity.priceNote shouldBe "online 15,43 € inkl. Gebühren"
        entity.free shouldBe false
    }

    @Test
    fun `records the admission price as presale when the venue offers no door sales`() {
        val url = "https://www.soda-berlin.de/de/events/ballermann-open-air-150826"
        val event = parse("soda-detail-open-air.html", url).shouldNotBeNull()

        event.eventDate shouldBe LocalDate.of(2026, 8, 15)
        event.startTime shouldBe LocalTime.of(14, 0)
        event.sourceId shouldBe "soda:ballermann-open-air-150826"
        // No "Abendkasse verfügbar" badge, so the 25 € admission is not a door price;
        // it is the presale price, and the fee-inclusive shop figure is only noted.
        event.pricePresale shouldBe BigDecimal("25")
        event.priceBoxOffice.shouldBeNull()
        event.priceNote shouldBe "online 27,17 € inkl. Gebühren"
        event.free shouldBe false
    }

    @Test
    fun `flags a free resident night from its zero euro admission`() {
        val url = "https://www.soda-berlin.de/de/events/salsa-sonntag-02-08-2026"
        val event = parse("soda-detail-free.html", url).shouldNotBeNull()

        event.title shouldBe "Salsa Sonntag"
        event.eventDate shouldBe LocalDate.of(2026, 8, 2)
        event.startTime shouldBe LocalTime.of(18, 0)
        event.free shouldBe true
        event.priceBoxOffice shouldBe BigDecimal("0")
        event.pricePresale.shouldBeNull()
        event.priceNote.shouldBeNull()
        // Nothing is sold online for this night, so there is no ticket link.
        event.ticketUrl.shouldBeNull()
        event.soldOut shouldBe false
    }

    @Test
    fun `reads the admission from a span-rendered info box on a night sold online and at the door`() {
        val url = "https://www.soda-berlin.de/de/events/famous-friday-09-10-2026"
        val event = parse("soda-detail-famous-friday-span.html", url).shouldNotBeNull()

        event.eventDate shouldBe LocalDate.of(2026, 10, 9)
        event.startTime shouldBe LocalTime.of(22, 0)
        // The JSON-LD offer is a number (15.43) on this page, not a string.
        event.pricePresale shouldBe BigDecimal("15")
        event.priceBoxOffice shouldBe BigDecimal("15")
        event.priceNote shouldBe "online 15,43 € inkl. Gebühren"
        event.free shouldBe false
    }

    @Test
    fun `reads the admission from a span-rendered info box on a door-only night`() {
        val url = "https://www.soda-berlin.de/de/events/soda-social-club-11-10-2026"
        val event = parse("soda-detail-social-club-span.html", url).shouldNotBeNull()

        event.title shouldBe "Soda Social Club"
        event.eventDate shouldBe LocalDate.of(2026, 10, 11)
        event.startTime shouldBe LocalTime.of(19, 0)
        // No online offer and an "Abendkasse verfügbar" badge: the 8 € is the door price only.
        event.priceBoxOffice shouldBe BigDecimal("8")
        event.pricePresale.shouldBeNull()
        event.priceNote.shouldBeNull()
        event.ticketUrl.shouldBeNull()
        event.free shouldBe false
    }

    @Test
    fun `flags a free night from a zero euro span-rendered info box`() {
        val event =
            parseHtml(
                """
                <html><body><h1 class="title">Salsa Sonntag</h1>
                <div class="service"><div class="content">
                  <span class="title h4 w-600"> 0 € </span>
                  <p class="description b1 color-gray mb--0">Eintritt</p>
                </div></div>
                <div class="rn-office-badge">✅ <span>Abendkasse verfügbar</span></div>
                </body></html>
                """.trimIndent()
            ).shouldNotBeNull()

        event.free shouldBe true
        event.priceBoxOffice shouldBe BigDecimal("0")
        event.pricePresale.shouldBeNull()
    }

    @Test
    fun `falls back to the JSON-LD name and start time when the page renders neither`() {
        val event =
            parseHtml(
                """
                <html><body><script type="application/ld+json">[{
                  "@type": "MusicEvent",
                  "name": "Halloween in der Kulturbrauerei - Samstag - 31. Oktober 2026 - Soda Club Berlin",
                  "startDate": "2026-10-31T22:00:00+01:00"
                }]</script></body></html>
                """.trimIndent()
            ).shouldNotBeNull()

        event.title shouldBe "Halloween in der Kulturbrauerei - Samstag"
        event.eventDate shouldBe LocalDate.of(2026, 10, 31)
        event.startTime shouldBe LocalTime.of(22, 0)
    }

    @Test
    fun `reads the sold-out flag and the cancelled status from the JSON-LD offer`() {
        val event =
            parseHtml(
                """
                <html><body><h1 class="title">Sodalicious</h1>
                <script type="application/ld+json">[{
                  "@type": "MusicEvent",
                  "name": "Sodalicious",
                  "startDate": "2026-08-01T22:00:00+02:00",
                  "eventStatus": "https://schema.org/EventCancelled",
                  "offers": [{"price": "12.00", "availability": " https://schema.org/SoldOut "}]
                }]</script></body></html>
                """.trimIndent()
            ).shouldNotBeNull()

        event.soldOut shouldBe true
        event.status shouldBe "CANCELLED"
        event.pricePresale shouldBe BigDecimal("12.00")
    }

    @Test
    fun `reads a rescheduled or moved-online status from the schema URL`() {
        fun statusOf(eventStatus: String) =
            parseHtml(
                """
                <html><body><h1 class="title">Sodalicious</h1>
                <script type="application/ld+json">[{
                  "@type": "MusicEvent",
                  "name": "Sodalicious",
                  "startDate": "2026-08-01T22:00:00+02:00",
                  "eventStatus": "$eventStatus"
                }]</script></body></html>
                """.trimIndent()
            ).shouldNotBeNull()
                .status

        statusOf("https://schema.org/EventRescheduled") shouldBe "POSTPONED"
        statusOf("https://schema.org/EventMovedOnline") shouldBe "RELOCATED"
        statusOf("https://schema.org/EventScheduled") shouldBe "SCHEDULED"
    }

    @Test
    fun `returns null for a page without an event title`() {
        parseHtml("<html><body></body></html>") shouldBe null
    }

    @Test
    fun `reads a live show from the line above LIVE in the blurb`() {
        // Event 13051.
        val show =
            parseHtml(
                """<html><body><h1 class="title">LOKI &amp; DR H.</h1>
                <p class="event-details">Loki X Dr. H<br>LIVE im KESSELHAUS<br><br>ZWISCHEN THERAPIE UND AUSNAHMEZUSTAND</p></body></html>"""
            ).shouldNotBeNull()

        show.eventType shouldBe EventType.CONCERT.name
        show.artists.map { it.name } shouldBe listOf("Loki", "Dr. H")
    }

    @Test
    fun `reads a Social Club line-up up to the rule and keeps a one-word DJ name whole`() {
        val event =
            parse("soda-detail-social-club-span.html", "https://www.soda-berlin.de/de/events/soda-social-club").shouldNotBeNull()

        event.eventType shouldBe EventType.PARTY.name
        event.artists.map { it.name to it.stage } shouldBe
            listOf(
                "El Puma DJ" to "Salsa",
                "DJ Tarrixa" to "Kizomba / Urban Kiz",
                "DJ Jimmy Goo" to "Bachata",
                "DJ Niko" to "Mambo"
            )
    }

    @Test
    fun `ends a dashed line-up with no rule at the first info line`() {
        // Event 15534: the info lines below the DJs became the artists 14176 to 14180.
        val night =
            parse(
                "soda-detail-x-mas-special-25.html",
                "https://www.soda-berlin.de/events/x-mas-special-25-12-2026-25-12-2026"
            ).shouldNotBeNull()

        night.artists.map { Triple(it.name, it.role, it.stage) } shouldBe
            listOf(
                Triple("DJ MiWe", ArtistRole.DJ, "Urban Dance"),
                Triple("DJ R’n’P", ArtistRole.DJ, "Urban Dance"),
                Triple("DJ VinzMarine", ArtistRole.DJ, "R’n’B & Hip-Hop"),
                Triple("DJ Junior", ArtistRole.DJ, "R’n’B & Hip-Hop"),
                Triple("Kai Breest", ArtistRole.DJ, "Crossover"),
                Triple("DJ Davido", ArtistRole.DJ, "Crossover"),
                Triple("DJ Guess", ArtistRole.DJ, "90er – 2010er"),
                Triple("DJ Track", ArtistRole.DJ, "90er – 2010er")
            )
    }

    @Test
    fun `ends a line-up with blank lines between the floors and no rule at the first info line`() {
        // Event 15535.
        val night =
            parse(
                "soda-detail-x-mas-special-26.html",
                "https://www.soda-berlin.de/events/x-mas-special-26-12-2026-26-12-2026"
            ).shouldNotBeNull()

        night.artists.map { it.name to it.stage } shouldBe
            listOf(
                "Kai Breest" to "Urban Dance",
                "DJ R’n’P" to "Urban Dance",
                "MixMasta Pumi" to "R’n’B & Hip-Hop",
                "DJ Amuze" to "R’n’B & Hip-Hop",
                "DJ Miss IRiE" to "Crossover",
                "DJ Guess" to "Crossover",
                "DJ Chris B" to "90er – 2010er",
                "DJ Little a" to "90er – 2010er",
                "Paul Debonaire" to "Techno & Electro",
                "DJ DefJam" to "Techno & Electro"
            )
    }

    @Test
    fun `puts each DJ on the room heading above, and bills a live band as the headliner`() {
        // Event 2558, Silvester.
        val night =
            parseHtml(
                """<html><body><h1 class="title">Silvester in der Kulturbrauerei</h1><p class="event-details">Booking<br>
                KESSELHAUS<br>360° Sound<br>Live Band: Party-Liveband „JCB“ &amp; DJ Guess<br>
                MASCHINENHAUS<br>Electro: Coon, Onkel Tom, GoaCamino<br>
                CLUB23<br>Urban Dance: DJ R’n’P &amp; DJ Solo<br>***<br>Tickets: 30 €</p></body></html>"""
            ).shouldNotBeNull()

        night.eventType shouldBe EventType.PARTY.name
        night.artists.map { Triple(it.name, it.role, it.stage) } shouldBe
            listOf(
                Triple("JCB", ArtistRole.HEADLINER, "KESSELHAUS"),
                Triple("DJ Guess", ArtistRole.DJ, "KESSELHAUS"),
                Triple("Coon", ArtistRole.DJ, "MASCHINENHAUS"),
                Triple("Onkel Tom", ArtistRole.DJ, "MASCHINENHAUS"),
                Triple("GoaCamino", ArtistRole.DJ, "MASCHINENHAUS"),
                Triple("DJ R’n’P", ArtistRole.DJ, "CLUB23"),
                Triple("DJ Solo", ArtistRole.DJ, "CLUB23")
            )
    }

    private fun <T> withInfoLines(block: () -> T): Pair<T, List<ILoggingEvent>> {
        val logger = LoggerFactory.getLogger(SodaDetailPageScraper::class.java) as Logger
        val appender = ListAppender<ILoggingEvent>().apply { start() }
        logger.addAppender(appender)
        return try {
            block() to appender.list.filter { it.level == Level.INFO }
        } finally {
            logger.detachAppender(appender)
            appender.stop()
        }
    }

    @Test
    fun `drops a night its blurb places live in the Kesselhaus, and logs the house and the source id`() {
        // Event 13051: Kesselhaus imports the same show.
        val url = "https://www.soda-berlin.de/events/loki-x-dr-h-28-12-2026"

        val (outOfScope, lines) = withInfoLines { scraper.isOutOfScope(fixtureDocument("soda/soda-detail-kesselhaus-live.html", url)) }

        outOfScope shouldBe true
        val line = lines.single()
        line.formattedMessage shouldBe "Skipping Soda event: it plays in the KESSELHAUS"
        line.keyValuePairs.associate { it.key to it.value } shouldBe mapOf(LogFields.EVENT_SOURCE_ID to "soda:loki-x-dr-h-28-12-2026")
    }

    @Test
    fun `keeps Silvester, which only heads its rooms with the other houses, with each room as a stage`() {
        // Event 2558.
        val url = "https://www.soda-berlin.de/events/silvester-in-der-kulturbrauerei-31-12-2026"
        val document = fixtureDocument("soda/soda-detail-silvester.html", url)

        scraper.isOutOfScope(document) shouldBe false
        val night = scraper.scrape(document, url).shouldNotBeNull()
        night.artists.mapNotNull { it.stage }.distinct() shouldBe
            listOf(
                "KESSELHAUS",
                "PALAIS",
                "MASCHINENHAUS",
                "SODA MAINFLOOR",
                "SODA 2ND FLOOR",
                "MOON CLUB",
                "SODA SALON",
                "SODA LOBBY",
                "CLUB23",
                "SODA LOUNGE",
                "ALTE KANTINE",
                "POOL & CIGARS",
                "PARTY-ZELT"
            )
    }

    @Test
    fun `reads the other house from either cue, case ignored, and not from prose or a bare heading`() {
        fun outOfScope(blurb: String) = scraper.isOutOfScope(Jsoup.parse("<p class=\"event-details\">$blurb</p>", "https://www.soda-berlin.de/events/x"))

        outOfScope("Act<br>LIVE im KESSELHAUS") shouldBe true
        outOfScope("Act<br>live im Maschinenhaus") shouldBe true
        outOfScope("Konzert im MASCHINENHAUS am 3. Januar") shouldBe true
        outOfScope("Gemeinsam wollen sie das Kesselhaus zum Jahresende aufmischen.") shouldBe false
        outOfScope("Booking<br>KESSELHAUS<br>Electro: Coon") shouldBe false
        outOfScope("Afterparty im Kesselhaus ab 23 Uhr") shouldBe false
    }

    @Test
    fun `a blurb that only mentions live music stays a party without artists`() {
        val night =
            parseHtml(
                """<html><body><h1 class="title">Famous Friday</h1><p class="event-details">Live DJs all night<br>Open end</p></body></html>"""
            ).shouldNotBeNull()

        night.eventType shouldBe EventType.PARTY.name
        night.artists.shouldBeEmpty()
    }
}
