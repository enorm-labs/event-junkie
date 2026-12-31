package de.norm.events.scraper.cosmiccomedy

import de.norm.events.common.stripMarkupOrNull
import de.norm.events.event.EventType
import de.norm.events.scraper.SCRAPER_JSON
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.TecPage
import de.norm.events.scraper.UNRESOLVED_EVENT_DATE
import de.norm.events.scraper.fixtureText
import de.norm.events.scraper.tecDescription
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldStartWith
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.LocalTime

/**
 * Parses static snapshots of the venue's The Events Calendar REST responses. Both pages of the
 * programme are kept, so the cursor and the tail of the listing are exercised on real data.
 */
class CosmicComedyApiScraperTest {
    private val scraper = CosmicComedyApiScraper()

    private val pageOne: TecPage by lazy { scraper.scrapePage(fixtureText("cosmiccomedy/cosmiccomedy-events-page1.json")) }
    private val pageTwo: TecPage by lazy { scraper.scrapePage(fixtureText("cosmiccomedy/cosmiccomedy-events-page2.json")) }
    private val events: List<ScrapedEvent> by lazy { pageOne.events + pageTwo.events }

    /**
     * The two events that decide whether a `Comedy Special` names an act, captured verbatim from
     * the live endpoint: the house night filed as both a special and a showcase, and a real
     * comedian's special filed without one.
     */
    private val showcaseSpecial: List<ScrapedEvent> by lazy {
        scraper.scrapePage(fixtureText("cosmiccomedy/cosmiccomedy-events-showcase-special.json")).events
    }

    private fun event(sourceId: String): ScrapedEvent = events.first { it.sourceId == sourceId }

    /** The ticket link of a one-event page whose event carries [description] and no `website`. */
    private fun ticketUrlOf(description: String): String? =
        scraper
            .scrapePage(
                """{"events":[{"slug":"juampi-gonzalez-oveja-negra-%c2%b7-berlin","start_date":"2026-11-22 20:00:00",""" +
                    """"title":"Juampi Gonz\u00e1lez &#8211; Oveja Negra","categories":[{"name":"Solo Show"}],""" +
                    """"description":"$description"}]}"""
            ).events
            .single()
            .ticketUrl

    @Test
    fun `parses a full page and hands back the API's own cursor`() {
        pageOne.events shouldHaveSize 50
        pageOne.nextPageUrl!! shouldContain "page=2"
    }

    @Test
    fun `stops at the last page, which states no cursor`() {
        pageTwo.events shouldHaveSize 7
        pageTwo.nextPageUrl.shouldBeNull()
    }

    @Test
    fun `reads a sold-out marker in the title and keeps the title as published`() {
        val json =
            fixtureText("cosmiccomedy/cosmiccomedy-events-showcase-special.json")
                .replace("IL POLIZIOTTO DEL FORMAGGIO 2026", "IL POLIZIOTTO DEL FORMAGGIO 2026 (SOLD OUT!!!)")
        val turbopaolo = scraper.scrapePage(json).events.single { it.title.startsWith("TURBOPAOLO") }
        turbopaolo.title shouldBe "TURBOPAOLO – IL POLIZIOTTO DEL FORMAGGIO 2026 (SOLD OUT!!!)"
        turbopaolo.soldOut shouldBe true
        showcaseSpecial.none { it.soldOut } shouldBe true
    }

    @Test
    fun `maps a fully populated event`() {
        val friday = event("cosmic_comedy:comedy-pizza-and-shots-showcase-friday-17")
        friday.title shouldBe "Comedy, Pizza and Shots – SHOWCASE FRIDAY"
        friday.eventType shouldBe EventType.COMEDY.name
        friday.eventDate shouldBe LocalDate.of(2026, 8, 7)
        friday.startTime shouldBe LocalTime.of(21, 0)
        friday.doorsTime shouldBe LocalTime.of(19, 0)
        friday.sourceUrl shouldBe "https://comedyclubberlin.com/event/comedy-pizza-and-shots-showcase-friday-17/"
        friday.imageUrl!! shouldStartWith "https://comedyclubberlin.com/wp-content/uploads/"
        // This night names no organizer; the club sets one on roughly half its listings.
        friday.promoters.shouldBeEmpty()
    }

    @Test
    fun `stores the Show line as the start and the API's start_date as the doors (#6685)`() {
        // "Doors: 19:00 Pizza: 20:15 Show: 21:00" under a start_date of 19:00, on every house night of both pages.
        val houseNights = events.filter { it.title.startsWith("Comedy, Pizza and Shots") }
        houseNights.size shouldBeGreaterThan 40
        houseNights.all { it.startTime == LocalTime.of(21, 0) } shouldBe true
        houseNights.all { it.doorsTime == LocalTime.of(19, 0) } shouldBe true
        // The NYE special prints the same timetable in <div>s, not <p>s.
        event("cosmic_comedy:new-years-eve-special").startTime shouldBe LocalTime.of(21, 0)
    }

    @Test
    fun `takes the printed Doors line over a start_date that disagrees with it`() {
        // This night's start_date reads 08:00, its description "Doors: 19:00".
        val saturday = event("cosmic_comedy:comedy-pizza-and-shots-showcase-saturday-35")
        saturday.doorsTime shouldBe LocalTime.of(19, 0)
        saturday.startTime shouldBe LocalTime.of(21, 0)
    }

    @Test
    fun `keeps start_date as the start and no doors where the description has no Show line`() {
        val turbopaolo = event("cosmic_comedy:turbopaolo-il-poliziotto-del-formaggio-2026")
        turbopaolo.startTime shouldBe LocalTime.of(20, 0)
        turbopaolo.doorsTime.shouldBeNull()
    }

    @Test
    fun `falls back to start_date as the doors where a Show line has no Doors line`() {
        val event =
            scraper
                .scrapePage(
                    """{"events":[{"slug":"late-show","start_date":"2027-01-08 22:00:00","title":"LATE SHOW",""" +
                        """"description":"<p>Pizza: 22:15<br />Show: 23:00</p>"}]}"""
                ).events
                .single()
        event.doorsTime shouldBe LocalTime.of(22, 0)
        event.startTime shouldBe LocalTime.of(23, 0)
    }

    @Test
    fun `decodes the HTML entities WordPress leaves in a title`() {
        // The API states "TURBOPAOLO &#8211; IL POLIZIOTTO…" and "NEW YEAR&#8217;S EVE SPECIAL".
        event("cosmic_comedy:turbopaolo-il-poliziotto-del-formaggio-2026").title shouldBe
            "TURBOPAOLO – IL POLIZIOTTO DEL FORMAGGIO 2026"
        events.none { it.title.contains("&#") } shouldBe true
    }

    @Test
    fun `flattens the description without the embedded ticket-widget script`() {
        val friday = event("cosmic_comedy:comedy-pizza-and-shots-showcase-friday-17")
        friday.description!! shouldContain "This show is in English!"
        // The field opens with a <script> whose body must not land in the description.
        events.none { it.description?.contains("universe.com/embed2.js") == true } shouldBe true
        events.none { it.description?.contains("data-widget-type") == true } shouldBe true
    }

    @Test
    fun `types every event as comedy, the club programming nothing else`() {
        events.all { it.eventType == EventType.COMEDY.name } shouldBe true
        events shouldHaveSize 57
    }

    @Test
    fun `stores no genre, the categories naming a format or a language`() {
        // "Showcase", "Open Mic", "Comedy Special", "English Language" — none is a musical genre.
        events.none { it.genre != null } shouldBe true
    }

    @Test
    fun `names the performer from the title only on a Comedy Special`() {
        // The club's own marker for a named act; those titles are all "<Performer> – <Show>".
        events.filter { event -> event.artists.any { event.title.startsWith(it.name) } }.map { it.artists.single().name } shouldBe
            listOf("TURBOPAOLO", "Lucas Lauriente", "Mike Rice", "Chris Andrade", "Dan Docimo", "Tereza Hossa")
    }

    @Test
    fun `bills a house night's acts, never its series title`() {
        // "Comedy, Pizza and Shots – SHOWCASE FRIDAY" names a series, not an act.
        event("cosmic_comedy:comedy-pizza-and-shots-showcase-friday-17").artists.map { it.name } shouldBe
            listOf("Maya Upchurch", "Roc Roc It", "Willy", "Ayla Merino")
        event("cosmic_comedy:comedy-pizza-and-shots-open-mic-thursday-6").artists.shouldBeEmpty()
    }

    @Test
    fun `bills the comedians a house night lists under THE ACTS`() {
        // Event 1506: the host line is not read, and the country codes are dropped.
        val description =
            "<p>The host: Dharmander Singh</p><p>★★★★★ THE ACTS ★★★★★</p>" +
                "<p>Ayla Merino (MEX)<br />Willy (NZL)<br />Roc Roc It (???)</p>" +
                "<p>★★★★★ OPENING TIMES ★★★★★</p><p>Doors: 19:00</p>"
        val json =
            """{"events":[{"slug":"comedy-pizza-and-shots-showcase-friday-32","start_date":"2026-10-30 19:00:00",""" +
                """"title":"Comedy, Pizza and Shots – SHOWCASE FRIDAY","categories":[{"name":"Showcase"}],""" +
                """"description":"$description"}]}"""
        scraper
            .scrapePage(json)
            .events
            .single()
            .artists
            .map { it.name } shouldBe listOf("Ayla Merino", "Willy", "Roc Roc It")
    }

    @Test
    fun `bills no comedian on a house night whose acts are to be announced`() {
        event("cosmic_comedy:comedy-pizza-and-shots-open-mic-thursday-25").artists.shouldBeEmpty()
    }

    @Test
    fun `reads an act list whose markup is divs, not paragraphs`() {
        event("cosmic_comedy:comedy-pizza-and-shots-showcase-saturday-18").artists.map { it.name } shouldBe
            listOf("Tommy Ferrari", "Cosmo", "David Adams", "Harshat Lingam")
    }

    @Test
    fun `leaves a special that is also a showcase without an artist`() {
        // The club filed one edition of its house night as a Comedy Special as well, and the part
        // before the dash was stored as the act "Laughs, Pizza & Shots" (#1789).
        val showcase = showcaseSpecial.first { it.sourceId == "cosmic_comedy:65129" }
        showcase.title shouldBe "Laughs, Pizza & Shots – English Comedy Night in the Heart of Berlin!"
        showcase.artists.shouldBeEmpty()
    }

    @Test
    fun `still names the performer on a special that is not a showcase`() {
        // The control from the same payload: the pair of categories decides, not the Special alone.
        val special = showcaseSpecial.first { it.sourceId == "cosmic_comedy:turbopaolo-il-poliziotto-del-formaggio-2026" }
        special.artists.single().name shouldBe "TURBOPAOLO"
    }

    @Test
    fun `names the performer from the title on a Solo Show too (#5123)`() {
        // Event 3758: the API's title and categories, verbatim.
        val json =
            """{"events":[{"slug":"juampi-gonzalez-oveja-negra-%c2%b7-berlin","start_date":"2026-11-22 20:00:00",""" +
                """"title":"Juampi Gonz\u00e1lez &#8211; Oveja Negra",""" +
                """"categories":[{"name":"Solo Show"},{"name":"Spanish Language"},{"name":"Spanish Show"}]}]}"""
        scraper
            .scrapePage(json)
            .events
            .single()
            .artists
            .map { it.name } shouldBe listOf("Juampi González")
    }

    @Test
    fun `leaves a sold-out marker at the front of the title out of the performer's name (#7814)`() {
        fun special(title: String): ScrapedEvent =
            scraper
                .scrapePage(
                    """{"events":[{"slug":"killian-sundermann-killian-dollar-baby","start_date":"2027-03-14 20:00:00",""" +
                        """"title":"$title","categories":[{"name":"Comedy Special"}]}]}"""
                ).events
                .single()
        val onSale = special("Killian Sundermann &#8211; Killian Dollar Baby")
        listOf("SOLD OUT! ", "SOLD OUT &#8211; ", "(SOLD OUT) ").forEach { marker ->
            val soldOut = special("${marker}Killian Sundermann &#8211; Killian Dollar Baby")
            soldOut.artists.map { it.name } shouldBe listOf("Killian Sundermann")
            soldOut.soldOut shouldBe true
            soldOut.storedTitle() shouldBe "Killian Sundermann – Killian Dollar Baby"
            soldOut.sourceId shouldBe onSale.sourceId
        }
    }

    @Test
    fun `takes the ticket link from the event's website before the embedded widget`() {
        // One event links its promoter's own shop; the rest fall back to the Universe listing.
        event("cosmic_comedy:turbopaolo-il-poliziotto-del-formaggio-2026").ticketUrl shouldBe
            "https://trinitymusic.de/event/2026-09-28-turbopaolo"
        event("cosmic_comedy:comedy-pizza-and-shots-showcase-friday-17").ticketUrl!! shouldStartWith
            "https://www.universe.com/events/"
    }

    @Test
    fun `falls back to a description link whose text names tickets (#5398)`() {
        // Neither event sets a website or embeds the Universe widget; each links a visiting act's own shop.
        event("cosmic_comedy:tereza-hossa-live-in-berlin").ticketUrl!! shouldStartWith
            "https://loveyourartist.com/en/profiles/spokes-gmbh-5OQQ41/events/tereza-hossa-berlin-"
        event("cosmic_comedy:the-hilarious-deep-amazing-berlin-comedy-show-with-gilli-apter").ticketUrl shouldBe
            "https://www.tickettailor.com/events/gilliaptercomedy/2169585"
    }

    @Test
    fun `reads a Spanish ENTRADAS link as the ticket link`() {
        // Event 3758: the enterticket.es link is the only one in its body.
        ticketUrlOf(ENTRADAS_LINK) shouldBe ENTRADAS_URL
    }

    @Test
    fun `takes no description link whose text does not name tickets`() {
        // The host's own site and a press review sit in the same descriptions.
        val description =
            "<p>Hosted by <a href='https://dharmandersingh.com/'>Dharmander Singh</a>, " +
                "praised by <a href='http://derstandard.at/'>derstandard.at</a>.</p>"
        ticketUrlOf(description).shouldBeNull()
        // A comedian whose night names no shop at all keeps no link.
        event("cosmic_comedy:mike-rice-cruel-little-man").ticketUrl.shouldBeNull()
    }

    @Test
    fun `skips a tickets link back to the club's own site for the next one`() {
        val description =
            "<p><a href='https://comedyclubberlin.com/events/'>All tickets</a></p>" +
                "<p><a href='mailto:w-masked@example.de'>Tickets by mail</a></p>$ENTRADAS_LINK"
        ticketUrlOf(description) shouldBe ENTRADAS_URL
    }

    @Test
    fun `prefers the embedded widget to a tickets link in the text`() {
        val description = "<div data-widget-type='universe' data-target-id=\\\"abc123\\\"></div>$ENTRADAS_LINK"
        ticketUrlOf(description) shouldBe "https://www.universe.com/events/abc123"
    }

    @Test
    fun `stores the organizer as the promoter, and none where the API states none`() {
        event("cosmic_comedy:turbopaolo-il-poliziotto-del-formaggio-2026").promoters shouldBe listOf("Trinity Music")
        // The club sets itself as organizer on its own nights, and leaves the field empty on 28.
        event("cosmic_comedy:comedy-pizza-and-shots-open-mic-thursday-6").promoters shouldBe listOf("Cosmic Comedy Berlin")
        events.count { it.promoters.isEmpty() } shouldBe 28
    }

    @Test
    fun `publishes no price on any event`() {
        events.forEach {
            it.pricePresale.shouldBeNull()
            it.priceBoxOffice.shouldBeNull()
            it.priceNote.shouldBeNull()
            it.free shouldBe false
        }
    }

    @Test
    fun `resolves every event to a date, a start time and a unique id`() {
        events.none { it.eventDate == UNRESOLVED_EVENT_DATE } shouldBe true
        events.none { it.startTime == null } shouldBe true
        // 57 dates resolve to only 11 distinct titles, so the slug is what identifies an event.
        events.map { it.sourceId }.toSet() shouldHaveSize 57
        events.map { it.title }.toSet() shouldHaveSize 11
    }

    @Test
    fun `degrades to an empty page for a body it cannot parse`() {
        val broken = scraper.scrapePage("not json at all")
        broken.events.shouldBeEmpty()
        broken.nextPageUrl.shouldBeNull()
    }

    @Test
    fun `degrades to an empty page for a body with no events array`() {
        val empty = scraper.scrapePage("""{"total":0,"total_pages":0}""")
        empty.events.shouldBeEmpty()
        empty.nextPageUrl.shouldBeNull()
    }

    // The club bolds the neighbourhood, the format and the door time (#5983).
    @Test
    fun `keeps the bold of a description`() {
        val showcase = event("cosmic_comedy:comedy-pizza-and-shots-showcase-friday-24").description.shouldNotBeNull()
        showcase shouldContain "**Berlin – Prenzlauer Berg**"
        showcase shouldContain "**Doors open at 7 PM**"
    }

    // Every reader takes the plain copy, so each event of the fixtures reads the words it read before #5983.
    @Test
    fun `strips the markup to the plain text the readers read before`() {
        val events =
            listOf(
                "cosmiccomedy/cosmiccomedy-events-page1.json",
                "cosmiccomedy/cosmiccomedy-events-page2.json",
                "cosmiccomedy/cosmiccomedy-events-showcase-special.json"
            ).flatMap { SCRAPER_JSON.readTree(fixtureText(it)).path("events").toList() }
        events.mapNotNull { it.tecDescription(keepMarkup = true) }.count { "**" in it } shouldBeGreaterThan 40
        events.forEach { stripMarkupOrNull(it.tecDescription(keepMarkup = true)) shouldBe it.tecDescription() }
    }
}

private const val ENTRADAS_URL = "https://www.enterticket.es/eventos/juampi-gonzalez-oveja-negra-berlin-855103"

private const val ENTRADAS_LINK = "<p><a href='$ENTRADAS_URL'>ENTRADAS</a></p>"
