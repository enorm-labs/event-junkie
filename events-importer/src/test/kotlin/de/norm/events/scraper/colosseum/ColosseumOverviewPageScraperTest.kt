package de.norm.events.scraper.colosseum

import de.norm.events.event.ArtistRole
import de.norm.events.event.EventStatus
import de.norm.events.event.EventType
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.fixtureDocument
import de.norm.events.scraper.wixFitted
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import tools.jackson.databind.json.JsonMapper
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalTime

/**
 * Unit tests for [ColosseumOverviewPageScraper].
 *
 * Parses a static snapshot of Colosseum's `/event` page (whose events live in the embedded
 * `wix-warmup-data` JSON) for deterministic, offline-safe testing without HTTP fetching. The states
 * the live programme did not happen to show — cancellation, tiered prices, a free event, a missing
 * slug or date — come from the hand-crafted `colosseum-overview-edge-cases.html` variant.
 */
class ColosseumOverviewPageScraperTest {
    private val scraper = ColosseumOverviewPageScraper()
    private val baseUrl = "https://www.colosseumberlin.com/event"

    private val events: List<ScrapedEvent> by lazy { parse("colosseum-overview.html") }
    private val edgeCaseEvents: List<ScrapedEvent> by lazy { parse("colosseum-overview-edge-cases.html") }

    private fun parse(fixture: String): List<ScrapedEvent> = scraper.scrape(fixtureDocument("colosseum/$fixture", baseUrl), baseUrl)

    private fun event(sourceId: String): ScrapedEvent = events.first { it.sourceId == sourceId }

    private fun edgeCaseEvent(sourceId: String): ScrapedEvent = edgeCaseEvents.first { it.sourceId == sourceId }

    /** The type of a one-event payload with this [title] and [subtitle]. */
    private fun typeOf(
        title: String,
        subtitle: String
    ): String? = scrapeOne(mapOf("title" to title, "description" to subtitle)).eventType

    /** The one event a payload of [fields], over a slug and a start date, yields. */
    private fun scrapeOne(fields: Map<String, Any>): ScrapedEvent = scrapeAll(mapOf("slug" to "probe") + fields).single()

    /** The events a payload of [events] yields, each over a start date. */
    private fun scrapeAll(vararg events: Map<String, Any>): List<ScrapedEvent> {
        val dated =
            events.map {
                mapOf("scheduling" to mapOf("config" to mapOf("startDate" to "2026-10-05T17:00:00.000Z", "timeZoneId" to "Europe/Berlin"))) + it
            }
        val payload = mapOf("appsWarmupData" to mapOf(WIX_EVENTS_APP to mapOf("widget" to mapOf("events" to mapOf("events" to dated)))))
        val html = "<script id=\"wix-warmup-data\" type=\"application/json\">${JsonMapper.builder().build().writeValueAsString(payload)}</script>"
        return scraper.scrape(Jsoup.parse(html, baseUrl), baseUrl)
    }

    @Test
    fun `reads a tail sold-out marker on an externally ticketed event before the title is cleaned`() {
        // Wix ticketing is ignored for an external sale (#2710); the title is the only signal (#4031).
        val external = mapOf("type" to 3, "external" to mapOf("registration" to "https://tickets.example.de/podcast"))
        val event = scrapeOne(mapOf("title" to "Podcast-Tour 2026  AUSVERKAUFT", "registration" to external))
        event.title shouldBe "Podcast-Tour 2026"
        event.sourceId shouldBe "colosseum:probe"
        event.soldOut shouldBe true
        scrapeOne(mapOf("title" to "Podcast-Tour 2026", "registration" to external)).soldOut shouldBe false
    }

    @Test
    fun `drops the design Christmas market and keeps the other events of the payload`() {
        // The live title of event 13095 (#4585), over two nights of the regular programme.
        val kept =
            scrapeAll(
                mapOf("slug" to "cornelia-funke", "title" to "Cornelia Funke", "description" to "Buchpremiere"),
                mapOf(
                    "slug" to "weihnachtsrodeo-indoor-design-weihnachtsmarkt-2",
                    "title" to "Weihnachtsrodeo - Indoor Design Weihnachtsmarkt",
                    "description" to "Weihnachtsrodeo der angesagte Indoor-Designmarkt für originelle und unkonventionelle Geschenkideen in Berlin."
                ),
                mapOf("slug" to "investment", "title" to "Investment", "description" to "Kinoevents 2026")
            )
        kept.map { it.sourceId } shouldBe listOf("colosseum:cornelia-funke", "colosseum:investment")
    }

    @ParameterizedTest
    @CsvSource(
        delimiter = '|',
        value = [
            "Weihnachtsrodeo - Indoor Design Weihnachtsmarkt | false",
            "WINTERMARKT | false",
            "Vintage Market im Colosseum | false",
            "Marktwirtschaft und Moral – ein Abend mit einem sehr langen Titel über Geld, Gier und die Frage, was bleibt | true",
            "Supermarket Sweep Live | true",
            "Annika Sala - Interaktive Lesung | true"
        ]
    )
    fun `drops a title that names a market, not one that only contains the letters`(
        title: String,
        kept: Boolean
    ) {
        scrapeAll(mapOf("slug" to "probe", "title" to title)).isNotEmpty() shouldBe kept
    }

    @Test
    fun `discovers every event in the warmup payload`() {
        events shouldHaveSize 18
    }

    @Test
    fun `maps a fully populated event`() {
        val funke = event("colosseum:cornelia-funke")
        funke.title shouldBe "Cornelia Funke"
        funke.subtitle shouldBe "Buchpremiere  »Emma glaubt nicht an Feen«"
        funke.eventType shouldBe EventType.READING.name
        funke.eventDate shouldBe LocalDate.of(2026, 9, 13)
        funke.startTime shouldBe LocalTime.of(15, 30)
        funke.endDate shouldBe LocalDate.of(2026, 9, 13)
        funke.endTime shouldBe LocalTime.of(17, 0)
        funke.sourceUrl shouldBe "https://www.colosseumberlin.com/details-registrierung/cornelia-funke"
        funke.imageUrl shouldBe wixFitted("fb623f_be9dd581db1b41dd8cfbff934388e18f~mv2.jpg")
        funke.pricePresale shouldBe BigDecimal("20.30")
        funke.priceNote.shouldBeNull()
        funke.ticketUrl shouldBe funke.sourceUrl
        funke.soldOut shouldBe false
        funke.status shouldBe EventStatus.SCHEDULED.name
    }

    @Test
    fun `converts the UTC start instant to the Berlin wall-clock time`() {
        // startDate is 2026-08-26T16:30:00Z; in Europe/Berlin (summer time) that is 18:30 — the
        // announced evening slot, not the 16:30 UTC value.
        val premiere = event("colosseum:philipp-ruch-und-anastasia-tikhomirova-feiern-premiere-im-colosseum")
        premiere.eventDate shouldBe LocalDate.of(2026, 8, 26)
        premiere.startTime shouldBe LocalTime.of(18, 30)
    }

    @Test
    fun `keeps an externally ticketed event on sale and links its shop`() {
        // Wix emits `"soldOut": true` for every event it does not sell tickets for itself, while the
        // page renders a working "Tickets kaufen" button pointing at the promoter's shop.
        val fussball = event("colosseum:der-fussball-mein-leben-ich")
        fussball.soldOut shouldBe false
        fussball.pricePresale.shouldBeNull()
        fussball.priceNote.shouldBeNull()
        fussball.ticketUrl shouldBe "https://shop.11freunde.de/tickets/der-fussball-mein-leben-und-ich-mit-thomas-schaaf.html#"
    }

    @Test
    fun `links the event's own page when Wix sells the tickets there`() {
        event("colosseum:gysis-begegnungen-mit-joe-kaeser").ticketUrl shouldBe
            "https://www.colosseumberlin.com/details-registrierung/gysis-begegnungen-mit-joe-kaeser"
    }

    @Test
    fun `links no page when the Wix sale is closed`() {
        // Registration status 1 (`CLOSED`): the page has no checkout, only the event.
        edgeCaseEvent("colosseum:anmeldung-geschlossen").ticketUrl.shouldBeNull()
    }

    @Test
    fun `types the house's own formats from its wording`() {
        // "… - Film: <title>" and the "Kinoevents" series are film nights, a "Buchpremiere" is a
        // reading, and a podcast recorded on stage is a staged show.
        event("colosseum:kalkofes-zeitreise-film-die-abenteuer-des-rabbi-jacob").eventType shouldBe EventType.SCREENING.name
        event("colosseum:investment").eventType shouldBe EventType.SCREENING.name
        event("colosseum:sebastian-becker-und-tara-louise-wittwer").eventType shouldBe EventType.READING.name
        event("colosseum:raum27-1-1").eventType shouldBe EventType.SHOW.name
    }

    @Test
    fun `recovers a reading from the shared Lesung cue`() {
        event("colosseum:annika-sala-interaktive-lesung").eventType shouldBe EventType.READING.name
    }

    @Test
    fun `types a novel's premiere as a reading, not as a screening in the house's own cinema`() {
        // The live subtitle of 2026-10-04, the venue's typo included (#2562).
        typeOf(
            "Christoph Kramer",
            "Christoph Kramer ist zurück! Der Fußballspieler, TV-Experte und Autor feiert nach seinem Debüt \"Das Leben fing im " +
                "Sommer an\" am 5. Oktober die Berlinprememiere zu seinem nächsten Roman \"Wolkenberührpunkt\" im historischen Berliner Kino."
        ) shouldBe EventType.READING.name
    }

    @ParameterizedTest
    @CsvSource(
        delimiter = '|',
        value = [
            "Joachim Meyerhoff & Melanie Garanin: Josse | Berliner Kinderbuchpremiere | READING",
            "Eine Autorin | stellt ihr neues Buch vor | READING",
            "Lesung im Kino | Ein Abend mit Texten | READING",
            "Kalkofes Zeitreise - Film: Die Abenteuer des Rabbi Jacob | nach dem Roman von Jean Halain | SCREENING",
            "Ein Abend über Romantik | Gespräch im historischen Berliner Kino | OTHER",
            "Ein Abend über das Tagebuch | Gespräch | OTHER",
            "Nosaj Thing x Daito Manabe | Berlin premiere | OTHER",
            "Freiluftkino | Sommerfilme | SCREENING"
        ]
    )
    fun `reads book cues as whole words and the house's own cinema as a place`(
        title: String,
        subtitle: String,
        type: String
    ) {
        typeOf(title, subtitle) shouldBe type
    }

    @Test
    fun `types a talk as a reading rather than defaulting to concert`() {
        // This is a talks-and-readings house, so a category-less event is not assumed to be a gig.
        event("colosseum:gysis-begegnungen-mit-philipp-hochmair").eventType shouldBe EventType.READING.name
        typeOf("themondaytalks", "") shouldBe EventType.READING.name
    }

    @Test
    fun `types a sing-along from its title, not from the strapline the house clones`() {
        event("colosseum:das-betreute-singen-september").eventType shouldBe EventType.CONCERT.name
        // The live 2026-10-14 listing gives the Reimanns' talk show the sing-along's strapline.
        typeOf(
            "DIE REIMANNS SABBELSTUNDE MIT MANU & KONNY",
            "Ihr wünscht euch eure Lieblingshits, wir spielen sie auf Zuruf - und singen sie gemeinsam"
        ) shouldBe EventType.OTHER.name
    }

    @Test
    fun `collapses the non-breaking spaces a pasted title carries`() {
        event("colosseum:josh-solo-wer-singt-dann-lieder-fur-dich-2").title shouldBe "JOSH. Solo - Wer singt dann Lieder für dich?"
        event("colosseum:babywho-connect").title shouldBe "babywho CONNECT"
    }

    @Test
    fun `derives no artists because the subtitles carry no support billing`() {
        events.filterNot { it.title.startsWith("Gysis Begegnungen") }.forEach { it.artists.shouldBeEmpty() }
    }

    @Test
    fun `bills the guest of a Gysis Begegnungen talk, with Gregor Gysi as its host`() {
        event("colosseum:gysis-begegnungen-mit-joe-kaeser").artists.map { it.name to it.role } shouldBe
            listOf("Joe Kaeser" to ArtistRole.HEADLINER, "Gregor Gysi" to ArtistRole.HEADLINER)
        // Event 10757 types its ellipsis.
        scrapeOne(mapOf("title" to "Gysis Begegnungen mit … Eva Mattes")).artists.map { it.name to it.role } shouldBe
            listOf("Eva Mattes" to ArtistRole.HEADLINER, "Gregor Gysi" to ArtistRole.HEADLINER)
    }

    @Test
    fun `bills the guest and the host a zu Gast bei strapline names, both top-billed (events 15451, 15808)`() {
        scrapeOne(mapOf("title" to "MISSVERSTEHEN SIE MICH RICHTIG", "description" to "Hanns Zischler zu Gast bei Gregor Gysi"))
            .artists
            .map { it.name to it.role } shouldBe listOf("Hanns Zischler" to ArtistRole.HEADLINER, "Gregor Gysi" to ArtistRole.HEADLINER)
    }

    @Test
    fun `ends the host's name at a bar that opens the talk's topic (event 17780)`() {
        scrapeOne(
            mapOf(
                "title" to "MISSVERSTEHEN SIE MICH RICHTIG",
                "description" to "Prof. Isabella M. Weber zu Gast bei Gregor Gysi | Antifaschistische Wirtschaftspolitik"
            )
        ).artists.map { it.name } shouldBe listOf("Isabella M. Weber", "Gregor Gysi")
    }

    @Test
    fun `strips the academic title from a talk's guest (event 15809)`() {
        scrapeOne(
            mapOf("title" to "MISSVERSTEHEN SIE MICH RICHTIG", "description" to "Prof. Dr. Frauke Brosius-Gersdorf zu Gast bei Kevin Kühnert")
        ).artists.map { it.name } shouldBe listOf("Frauke Brosius-Gersdorf", "Kevin Kühnert")
    }

    @Test
    fun `bills the act a subtitle opens with when it repeats the title, in the subtitle's spelling (event 15856)`() {
        scrapeOne(mapOf("title" to "BOMBARGO", "description" to "Bombargo kommen nach Berlin und bringen ihre Mischung aus Indie mit."))
            .artists shouldBe listOf(ScrapedArtist("Bombargo", ArtistRole.HEADLINER, titleDerived = true))
        scrapeOne(mapOf("title" to "Sofie Hagen", "description" to "I Think Some of This is My Fault")).artists.shouldBeEmpty()
        scrapeOne(
            mapOf(
                "title" to "Das Betreute Singen on Ice",
                "description" to "Ihr wünscht euch eure Lieblingshits, wir spielen sie auf Zuruf - und singen sie gemeinsam"
            )
        ).artists.shouldBeEmpty()
        scrapeOne(mapOf("title" to "Bombargo", "description" to "Bombargofans aller Länder")).artists.shouldBeEmpty()
    }

    @Test
    fun `bills the title as the act when the subtitle names a tour (event 17147)`() {
        scrapeOne(mapOf("title" to "Das Paradies", "description" to "TOUR - „Der Spuk, der uns verbindet“"))
            .artists shouldBe listOf(ScrapedArtist("Das Paradies", ArtistRole.HEADLINER, titleDerived = true))
        scrapeOne(mapOf("title" to "Das Paradies", "description" to "Touristen willkommen")).artists.shouldBeEmpty()
    }

    @Test
    fun `bills both halves of a title that names its own special guest`() {
        // Event 12025.
        val event = scrapeOne(mapOf("title" to "Peter Broderick & The Winterage Men with special guest Marlais"))
        event.artists.map { it.name to it.role } shouldBe
            listOf("Peter Broderick & The Winterage Men" to ArtistRole.HEADLINER, "Marlais" to ArtistRole.SUPPORT)
    }

    @Test
    fun `leaves the fields the source never publishes empty`() {
        events.forEach {
            it.doorsTime.shouldBeNull()
            it.description.shouldBeNull()
            it.genre.shouldBeNull()
        }
    }

    @Test
    fun `marks a cancelled event`() {
        edgeCaseEvent("colosseum:abgesagte-lesung").status shouldBe EventStatus.CANCELLED.name
    }

    @Test
    fun `marks a sold-out event and notes its price range`() {
        val soldOut = edgeCaseEvent("colosseum:ausverkaufter-abend-mit-raengen")
        soldOut.soldOut shouldBe true
        soldOut.pricePresale shouldBe BigDecimal("12.00")
        soldOut.priceNote shouldBe "€12.00 – €30.00"
    }

    @Test
    fun `keeps a zero-price event at zero so free entry is derived downstream`() {
        edgeCaseEvent("colosseum:eintritt-frei").pricePresale shouldBe BigDecimal("0.00")
    }

    @Test
    fun `skips entries without a slug or a resolvable date`() {
        edgeCaseEvents.map { it.storedTitle() } shouldBe
            listOf(
                "Abgesagte Lesung",
                "Ausverkaufter Abend mit Rängen",
                "Vorverkauf beim Veranstalter",
                "Eintritt frei",
                "Anmeldung geschlossen",
                "DIE REIMANNS SABBELSTUNDE MIT MANU & KONNY"
            )
    }

    @Test
    fun `reads a postponement from the title, where Wix still says scheduled`() {
        // The live payload of 2026-09-28: Wix `status` 0, the notice only in the title (#2007).
        val postponed =
            edgeCaseEvent("colosseum:die-reimanns-sabbelstunde-mit-manu-konny-wird-verschoben")
                .toEventEntity(venueId = 1L, venueSlug = "colosseum", eventSourceId = 1L)
        postponed.status shouldBe EventStatus.POSTPONED.name
        postponed.title shouldBe "DIE REIMANNS SABBELSTUNDE MIT MANU & KONNY"
        postponed.slug shouldBe "${postponed.eventDate}-colosseum-die-reimanns-sabbelstunde-mit-manu-konny"
    }

    @Test
    fun `returns an empty list when the page has no warmup payload`() {
        val document = Jsoup.parse("<html><body></body></html>", baseUrl)
        scraper.scrape(document, baseUrl).shouldBeEmpty()
    }

    @Test
    fun `stores no end when the venue hides it`() {
        // Wix fills an end for every event; `endDateHidden: true` is the venue saying it means nothing (ADR-029).
        val free = edgeCaseEvent("colosseum:eintritt-frei")
        free.endDate.shouldBeNull()
        free.endTime.shouldBeNull()
    }

    private companion object {
        /** Wix Events' app definition id, the key the payload files its widgets under. */
        const val WIX_EVENTS_APP = "140603ad-af8d-84a5-2c80-a0f60cb47351"
    }
}
