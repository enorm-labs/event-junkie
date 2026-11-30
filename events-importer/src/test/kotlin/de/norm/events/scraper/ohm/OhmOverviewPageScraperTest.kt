package de.norm.events.scraper.ohm

import de.norm.events.event.ArtistRole
import de.norm.events.event.EventStatus
import de.norm.events.event.EventType
import de.norm.events.scraper.AcceptedLimitations
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.fixtureDocument
import de.norm.events.scraper.fixtureText
import de.norm.events.scraper.splitBackToBack
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/**
 * Unit tests for [OhmOverviewPageScraper].
 *
 * Parses a static snapshot of OHM Berlin's home page with a **fixed clock**, because the venue's
 * dates carry no year and are resolved relative to today. The year-rollover, missing-time and
 * placeholder-lineup cases the live two-night listing could not show come from the hand-crafted
 * `ohm-overview-edge-cases.html` variant.
 */
class OhmOverviewPageScraperTest {
    private val baseUrl = "https://ohmberlin.com/"

    /** The day the live fixture was captured: the 01/08 night is tonight, the 31/07 one just ended. */
    private val captureClock: Clock = Clock.fixed(Instant.parse("2026-08-01T12:00:00Z"), ZoneId.of("Europe/Berlin"))

    /** Late December, so a 02/01 date must resolve to the *next* year and a 30/12 one to this year. */
    private val newYearClock: Clock = Clock.fixed(Instant.parse("2026-12-30T12:00:00Z"), ZoneId.of("Europe/Berlin"))

    private fun scrape(
        fixture: String,
        clock: Clock
    ): List<ScrapedEvent> = OhmOverviewPageScraper(clock).scrape(fixtureDocument("ohm/$fixture", baseUrl), baseUrl)

    private val events: List<ScrapedEvent> by lazy { scrape("ohm-overview.html", captureClock) }
    private val edgeCases: List<ScrapedEvent> by lazy { scrape("ohm-overview-edge-cases.html", newYearClock) }

    @Test
    fun `discovers every event on the listing`() {
        events shouldHaveSize 2
    }

    @Test
    fun `maps a fully populated event`() {
        val animalia = events.first { it.title == "Animalia" }
        animalia.eventType shouldBe EventType.PARTY.name
        animalia.eventDate shouldBe LocalDate.of(2026, 8, 1)
        animalia.startTime shouldBe LocalTime.of(23, 59)
        animalia.sourceUrl shouldBe baseUrl
        animalia.sourceId shouldBe "ohm:2026-08-01-animalia"
        animalia.status shouldBe EventStatus.SCHEDULED.name
    }

    @Test
    fun `stores every night Techno, since the club programmes it and the site names no style`() {
        AcceptedLimitations.withHouseGenre(EventSource.OHM, events).map { it.genre }.distinct() shouldBe listOf("Techno")
    }

    @Test
    fun `stores the lineup as DJs and never the title`() {
        val ouch = events.first { it.title == "Ouch x FemmeDecks" }
        ouch.artists.map { it.name } shouldBe listOf("Godsfave", "Kontronatura", "missteikk", "Rafush")
        ouch.artists.map { it.role }.toSet() shouldBe setOf(ArtistRole.DJ)
    }

    @Test
    fun `keeps a night that has just ended in the current year`() {
        // 31/07 is the day before the capture date; rolling it forward a year would be wrong.
        val ouch = events.first { it.title == "Ouch x FemmeDecks" }
        ouch.eventDate shouldBe LocalDate.of(2026, 7, 31)
        ouch.startTime shouldBe LocalTime.of(23, 0)
    }

    @Test
    fun `publishes no prices or ticket links`() {
        events.forEach {
            it.pricePresale.shouldBeNull()
            it.priceBoxOffice.shouldBeNull()
            it.ticketUrl.shouldBeNull()
            it.soldOut shouldBe false
        }
    }

    @Test
    fun `rolls a January date into the next year when seen from late December`() {
        edgeCases.first { it.title == "New Year Reset" }.eventDate shouldBe LocalDate.of(2027, 1, 2)
    }

    @Test
    fun `keeps a late-December date in the current year`() {
        edgeCases.first { it.title == "Tonight, Time TBC" }.eventDate shouldBe LocalDate.of(2026, 12, 30)
    }

    @Test
    fun `leaves the start time empty when the venue lists none`() {
        edgeCases.first { it.title == "Tonight, Time TBC" }.startTime.shouldBeNull()
    }

    @Test
    fun `drops placeholder and role labels from the lineup`() {
        edgeCases.first { it.title == "Tonight, Time TBC" }.artists.map { it.name } shouldBe listOf("Rroxymore")
    }

    @Test
    fun `skips an item without a title or without a parseable date`() {
        edgeCases.map { it.title } shouldBe listOf("New Year Reset", "Tonight, Time TBC")
    }

    // LA CASITA, 24/09 (#1756): the venue's brackets mark a live act and two credits that are not music.
    @Test
    fun `bills a live act as live and drops painting and installation credits`() {
        val html =
            """
            <ul class="event-list"><li class="event-item">
                <div class="event-date"><h2>24/09</h2></div>
                <div class="event-time">22:00</div>
                <h2 class="event-title">LA CASITA</h2>
                <div class="event-lineup medium-type">Banu <br />
            CH3LO <br />
            DJ TOWER<br />
            Huamaniser<br />
            V. (OPERA live)<br />
            SPICY LAB (VCO & THIRTEEN DOZE) <br />
            TEO CLAVERO (Live Painting)<br />
            S.O.N.O.S (Sonic Visual Installation)</div>
            </li></ul>
            """.trimIndent()

        val event = OhmOverviewPageScraper(captureClock).scrape(Jsoup.parse(html, baseUrl), baseUrl).single()

        event.artists.map { it.name to it.role } shouldBe
            listOf(
                "Banu" to ArtistRole.DJ,
                "CH3LO" to ArtistRole.DJ,
                "DJ TOWER" to ArtistRole.DJ,
                "Huamaniser" to ArtistRole.DJ,
                "V." to ArtistRole.LIVE,
                "SPICY LAB" to ArtistRole.DJ
            )
    }

    @Test
    fun `drops a night's part headings and the speakers of its talk, and a VJ credit`() {
        // Schallträume, 4 October 2026, as printed.
        val html =
            """
            <ul class="event-list"><li class="event-item">
                <div class="event-date"><h2>04/10</h2></div>
                <div class="event-time">20:00</div>
                <h2 class="event-title">Schallträume</h2>
                <div class="event-lineup medium-type">Panel Talk [ 20:00 ]<br />
            Academy of Subcultural Understanding<br />
            With Dimitri Hegemann, Greta Bukowski, Maggie Zaios &amp; Martin Fuller<br />
            <br />
            Club [ 22:00 ]<br />
            Audrey Danza<br />
            Ceasul<br />
            ELSA<br />
            Laima Adelaide<br />
            <br />
            laserlake (VJs)</div>
            </li></ul>
            """.trimIndent()

        val event = OhmOverviewPageScraper(captureClock).scrape(Jsoup.parse(html, baseUrl), baseUrl).single()

        event.artists.map { it.name } shouldBe listOf("Audrey Danza", "Ceasul", "ELSA", "Laima Adelaide")
    }

    // BRAINDANCE, 03/10, and NICE 2 BE NICE, 17/10, as printed (#2417).
    @Test
    fun `a back-to-back billing splits at the import boundary, and a bracketed set note is dropped`() {
        val html =
            """
            <ul class="event-list"><li class="event-item">
                <div class="event-date"><h2>03/10</h2></div>
                <div class="event-time">23:59</div>
                <h2 class="event-title">BRAINDANCE</h2>
                <div class="event-lineup medium-type">Makam b2b Tafkamp<br />
            [ All Night Long ]<br />
            </div>
            </li><li class="event-item">
                <div class="event-date"><h2>17/10</h2></div>
                <div class="event-time">23:59</div>
                <h2 class="event-title">NICE 2 BE NICE</h2>
                <div class="event-lineup medium-type">Asphalt DJ<br />
            Jesse G b2b DJ Heartbreak<br />
            Reduks (LIVE) <br />
            Shuray &amp; Walle b2b Naomi <br />
            </div>
            </li></ul>
            """.trimIndent()

        val (braindance, nice) = OhmOverviewPageScraper(captureClock).scrape(Jsoup.parse(html, baseUrl), baseUrl)

        braindance.artists.flatMap { splitBackToBack(it) }.map { it.name to it.role } shouldBe listOf("Makam" to ArtistRole.DJ, "Tafkamp" to ArtistRole.DJ)
        nice.artists.flatMap { splitBackToBack(it) }.map { it.name to it.role } shouldBe
            listOf(
                "Asphalt DJ" to ArtistRole.DJ,
                "Jesse G" to ArtistRole.DJ,
                "DJ Heartbreak" to ArtistRole.DJ,
                "Reduks" to ArtistRole.LIVE,
                "Shuray & Walle" to ArtistRole.DJ,
                "Naomi" to ArtistRole.DJ
            )
    }

    // Awkwardly Social, 09/10, subglow, 18/10, and Objekt, 01/11, as printed (#2439).
    @Test
    fun `strips a set length from an act and drops a secret lineup slot`() {
        val html =
            """
            <ul class="event-list"><li class="event-item">
                <div class="event-date"><h2>09/10</h2></div>
                <div class="event-time">22:00</div>
                <h2 class="event-title">Awkwardly Social</h2>
                <div class="event-lineup medium-type">Pariah (4h set)<br />
            Katiusha <br />
            cheng nwsh</div>
            </li><li class="event-item">
                <div class="event-date"><h2>18/10</h2></div>
                <div class="event-time">15:00</div>
                <h2 class="event-title">subglow &#8211; Special Anniversary 12 hour Edition</h2>
                <div class="event-lineup medium-type">CCL <br />
            + Secret Lineup</div>
            </li><li class="event-item">
                <div class="event-date"><h2>01/11</h2></div>
                <div class="event-time">15:00</div>
                <h2 class="event-title">Objekt&#8217;s Miraculous Kaleidoscopic Psychedelic Technicolor Wormhole</h2>
                <div class="event-lineup medium-type">Objekt<br />
            + Secret Guest tab</div>
            </li></ul>
            """.trimIndent()

        val (awkward, subglow, objekt) = OhmOverviewPageScraper(captureClock).scrape(Jsoup.parse(html, baseUrl), baseUrl)

        awkward.artists.map { it.name to it.role } shouldBe listOf("Pariah" to ArtistRole.DJ, "Katiusha" to ArtistRole.DJ, "cheng nwsh" to ArtistRole.DJ)
        subglow.artists.map { it.name } shouldBe listOf("CCL")
        objekt.artists.map { it.name } shouldBe listOf("Objekt")
    }

    // subglow, 18/10, as printed after the venue numbered its guest slots (#3512).
    @Test
    fun `drops numbered guest slots and keeps an act whose name starts with Guest`() {
        val html =
            """
            <ul class="event-list"><li class="event-item">
                <div class="event-date"><h2>18/10</h2></div>
                <div class="event-time">15:00</div>
                <h2 class="event-title">subglow &#8211; Special Anniversary 12 hour Edition</h2>
                <div class="event-lineup medium-type">CCL <br />
            + Guest 1<br />
            + Guest 2<br />
            + Guest 3<br />
            + Guest 4</div>
            </li><li class="event-item">
                <div class="event-date"><h2>19/10</h2></div>
                <div class="event-time">22:00</div>
                <h2 class="event-title">Guest Night</h2>
                <div class="event-lineup medium-type">Guest Lister<br />
            GUESTS<br />
            +Guest<br />
            Guest 12</div>
            </li></ul>
            """.trimIndent()

        val (subglow, guestNight) = OhmOverviewPageScraper(captureClock).scrape(Jsoup.parse(html, baseUrl), baseUrl)

        subglow.artists.map { it.name to it.role } shouldBe listOf("CCL" to ArtistRole.DJ)
        guestNight.artists.map { it.name } shouldBe listOf("Guest Lister")
    }

    @Test
    fun `drops a special guest, a surprise resident and surprise guests`() {
        // #5763
        lineupOf("Ly Sas", "+Special Guest", "Camilla Rae", "Surprise Resident", "Surprise Guests", "Guest Lister") shouldBe
            listOf("Ly Sas", "Camilla Rae", "Guest Lister")
    }

    @Test
    fun `credits the label a label night names as its promoter`() {
        val html =
            """
            <ul class="event-list"><li class="event-item">
                <div class="event-date"><h2>05/12</h2></div>
                <div class="event-time">23:00</div>
                <h2 class="event-title">Harmony Label Night</h2>
                <div class="event-lineup medium-type">Ayū &amp; BB. angel (LIVE)<br />
            Blu:sh</div>
            </li></ul>
            """.trimIndent()

        val night = OhmOverviewPageScraper(novemberClock).scrape(Jsoup.parse(html, baseUrl), baseUrl).single()

        night.promoters shouldBe listOf("Harmony")
        night.artists.map { it.name } shouldBe listOf("Ayū", "BB. angel", "Blu:sh")
    }

    /** The day the `ohm-overview-disciplines.html` listing was captured. */
    private val novemberClock: Clock = Clock.fixed(Instant.parse("2026-11-06T12:00:00Z"), ZoneId.of("Europe/Berlin"))

    private val disciplines: List<ScrapedEvent> by lazy { scrape("ohm-overview-disciplines.html", novemberClock) }

    private fun billing(title: String) = disciplines.first { it.title == title }.artists.map { it.name to it.role }

    private fun lineupOf(vararg lines: String): List<String> {
        val html =
            """
            <ul class="event-list"><li class="event-item">
                <div class="event-date"><h2>20/11</h2></div>
                <h2 class="event-title">Night</h2>
                <div class="event-lineup">${lines.joinToString("<br />")}</div>
            </li></ul>
            """.trimIndent()
        return OhmOverviewPageScraper(novemberClock)
            .scrape(Jsoup.parse(html, baseUrl), baseUrl)
            .single()
            .artists
            .map { it.name }
    }

    @Test
    fun `reads only the music section of a night headed by discipline, without the trailing slashes`() {
        billing("KOOKOO") shouldBe
            listOf(
                "Marta De Pascalis" to ArtistRole.LIVE,
                "Rabih Beaini" to ArtistRole.DJ,
                "Mieko Suzuki" to ArtistRole.DJ,
                "ARA" to ArtistRole.DJ
            )
    }

    @Test
    fun `reads every line of a night without a discipline heading`() {
        lineupOf("Rrose", "a tagline that is an act") shouldBe listOf("Rrose", "a tagline that is an act")
    }

    @Test
    fun `bills nobody when no section of a night is music`() {
        lineupOf(":: art", "CARLY FISCHER", ":: talk", "Someone").shouldBeEmpty()
    }

    @Test
    fun `resumes at a later music heading, and takes a heading in any case or with a slash`() {
        lineupOf("tagline", ":: art", "Painter", ":: MUSIC/", "Rrose/", ":: art/", "Sculptor") shouldBe listOf("Rrose")
    }

    @Test
    fun `an exhibition credit is no act, and a performer's bracket keeps the act billed`() {
        billing("LA CASITA") shouldBe
            listOf(
                "Rrose" to ArtistRole.DJ,
                "Renáta G. Polonkai" to ArtistRole.LIVE,
                "Serena Landriel" to ArtistRole.DJ
            )
    }

    @Test
    fun `reads a set note in brackets off the act`() {
        lineupOf("V. (Opera live)", "Renáta G. Polonkai (Live Soprano)") shouldBe listOf("V.", "Renáta G. Polonkai")
    }

    @Test
    fun `a placeholder with a trailing slash bills nobody`() {
        billing("Anarchy in the Club").shouldBeEmpty()
        lineupOf("/", "TBA /").shouldBeEmpty()
    }

    @Test
    fun `keeps a slash inside a name`() {
        lineupOf("AC/DC", "AC/DC/") shouldBe listOf("AC/DC", "AC/DC")
    }

    @Test
    fun `drops a trailing and friends and keeps the act`() {
        billing("Neighbourhood") shouldBe listOf("Tim Reaper" to ArtistRole.DJ)
        lineupOf("Tim Reaper & Friends (live)", "Friends of Dean & friends") shouldBe listOf("Tim Reaper", "Friends of Dean")
        lineupOf("Peter & Friends Of Mine") shouldBe listOf("Peter & Friends Of Mine")
    }

    @Test
    fun `splits an ampersand pair and reads a shared live bracket as live for both`() {
        billing("JiāLa 2 Year Anniversary") shouldBe
            listOf(
                "CosmoCxndy" to ArtistRole.DJ,
                "Jiannyuh" to ArtistRole.DJ,
                "Temple Rat" to ArtistRole.LIVE,
                "Linchi" to ArtistRole.LIVE,
                "Jing Lekker" to ArtistRole.DJ,
                "Short Finger" to ArtistRole.DJ,
                "ENNIO" to ArtistRole.DJ,
                "Mohamad Kafarsoussa" to ArtistRole.DJ
            )
    }

    @Test
    fun `drops a visuals credit and leaves a b2b line for the import boundary`() {
        billing("Sneaker Social Club") shouldBe
            listOf(
                "Demdike Stare" to ArtistRole.LIVE,
                "ojoo" to ArtistRole.DJ,
                "Appleblim b2b Tempestfeather" to ArtistRole.DJ,
                "Low End Activist" to ArtistRole.DJ
            )
        lineupOf("Visuals by Traynor", "Visuals Department") shouldBe listOf("Visuals Department")
    }

    @Test
    fun `splits a line at a special guest`() {
        billing("Last Resort x Radical Sounds Latin America").map { it.first } shouldBe
            listOf("Siete Catorce", "Orieta Chrem", "Viiaan", "Dakn داكنْ", "Mauricio Takara", "Basy Tropikalne")
        lineupOf("Viiaan, special guest TBA") shouldBe listOf("Viiaan")
        lineupOf("Viiaan (with X, special guest Y)") shouldBe listOf("Viiaan")
    }

    @Test
    fun `splits a cross-billed pair and keeps a name that ends in X`() {
        billing("TETAS LOCAS").map { it.first } shouldBe listOf("Hypercosita", "Mama Snake", "Isa GT", "JASSS", "Kontronatura", "LIL RISK", "Sanaz")
        lineupOf("Sadat X") shouldBe listOf("Sadat X")
    }

    @Test
    fun `leaves a known duo and a backing band whole`() {
        lineupOf("Chase & Status", "Jack & The Band") shouldBe listOf("Chase & Status", "Jack & The Band")
    }

    @Test
    fun `changes no night the new rules do not name`() {
        billing("poems").map { it.first } shouldBe listOf("Scratcha DVA", "Shannen SP", "Genus Aix", "dérive", "pesadj")
        billing("Tresor x RA25").map { it.first } shouldBe
            listOf(
                "Beatrice M. b2b Appleblim b2b Peverelist",
                "Chloe Lula",
                "gyrofield",
                "Nídia",
                "Paperclip Minimiser",
                "Pavel Milyakov",
                "Ship Sket",
                "Slimzee"
            )
    }

    // The fixtures predate the posters, which the venue added in September 2026 (#1777).
    @Test
    fun `reads the night's poster and leaves the image empty where there is none`() {
        val html =
            """
            <ul class="event-list"><li class="event-item">
                <div class="event-item-details">
                    <div class="event-item-details-more">
                        <div class="event-date"><h2>24/09</h2></div>
                        <div class="event-time">22:00</div>
                        <h2 class="event-title">LA CASITA</h2>
                        <div class="event-lineup medium-type">Banu</div>
                    </div>
                </div>
                <div class="event-poster">
                    <img width="719" height="900" src="https://ohmberlin.com/wp-content/uploads/2026/09/Screenshot-2026-09-07-at-20.02.27-719x900.png" class="attachment-medium size-medium" alt="" />
                </div>
                <div class="event-item-hidden"><div class="event-poster-mobile">
                    <img width="719" height="900" src="https://ohmberlin.com/wp-content/uploads/2026/09/Screenshot-2026-09-07-at-20.02.27-719x900.png" alt="" />
                </div></div>
            </li></ul>
            """.trimIndent()

        val event = OhmOverviewPageScraper(captureClock).scrape(Jsoup.parse(html, baseUrl), baseUrl).single()

        event.imageUrl shouldBe "https://ohmberlin.com/wp-content/uploads/2026/09/Screenshot-2026-09-07-at-20.02.27-719x900.png"
        events.forEach { it.imageUrl.shouldBeNull() }
    }

    @Test
    fun `returns an empty list for a page without an event list`() {
        val document = Jsoup.parse("<html><body><section class='events'></section></body></html>", baseUrl)
        OhmOverviewPageScraper(captureClock).scrape(document, baseUrl).shouldBeEmpty()
    }

    @Test
    fun `bills each act a room heads in brackets on that room`() {
        val html =
            fixtureText("ohm/ohm-overview.html")
                .replace("Rafush", "Vorraum (Harba &amp; Delta Division Live)")
        val ouch = OhmOverviewPageScraper(captureClock).scrape(Jsoup.parse(html, baseUrl), baseUrl).first { it.title == "Ouch x FemmeDecks" }
        ouch.artists.takeLast(2) shouldBe
            listOf(ScrapedArtist("Harba", ArtistRole.LIVE, stage = "Vorraum"), ScrapedArtist("Delta Division", ArtistRole.LIVE, stage = "Vorraum"))
    }

    @Test
    fun `credits the crews a pair title names, but not Tresor, which shares the house`() {
        // #5080
        disciplines.single { it.title == "Last Resort x Radical Sounds Latin America" }.promoters shouldBe
            listOf("Last Resort", "Radical Sounds Latin America")
        disciplines.single { it.title == "Tresor x RA25" }.promoters shouldBe listOf("RA25")
    }
}
