package de.norm.events.scraper.silentgreen

import de.norm.events.event.ArtistRole
import de.norm.events.event.EventType
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.LocalTime

/**
 * Unit tests for [SilentGreenMonthPageScraper], parsing saved snapshots of the `/programm`
 * calendar for August and September 2026, of January 2027 with the CTM nights, and of an empty future month.
 */
class SilentGreenMonthPageScraperTest {
    private val scraper = SilentGreenMonthPageScraper()

    private val augustUrl = "https://www.silent-green.net/programm"
    private val septemberUrl = "https://www.silent-green.net/programm/2026/9"
    private val emptyUrl = "https://www.silent-green.net/programm/2027/1"

    private fun parse(
        fixture: String,
        baseUrl: String
    ): List<ScrapedEvent> = scraper.scrape(fixtureDocument("silentgreen/$fixture", baseUrl), baseUrl)

    private val august by lazy { parse("silentgreen-month-august.html", augustUrl) }
    private val september by lazy { parse("silentgreen-month-september.html", septemberUrl) }

    @Test
    fun `scrape extracts one event per listed calendar day`() {
        august shouldHaveSize 53
    }

    @Test
    fun `scrape maps every calendar field of a concert row`() {
        val concert = august.first { it.eventDate == LocalDate.of(2026, 8, 2) && it.eventType == EventType.CONCERT.name }

        concert.title shouldBe "HTRK + Loraine James"
        concert.eventDate shouldBe LocalDate.of(2026, 8, 2)
        concert.startTime shouldBe LocalTime.of(19, 45)
        concert.sourceUrl shouldBe "https://www.silent-green.net/programm/detail/htrk"
        concert.sourceId shouldBe "silent_green:2026-08-02-htrk"
        concert.ticketUrl shouldBe "https://ra.co/events/2478204"
        concert.soldOut shouldBe true
        concert.status shouldBe "SCHEDULED"
        concert.promoters shouldContainExactly listOf("Berlin Atonal", "silent green")
        concert.artists.map { it.name } shouldContainExactly listOf("HTRK", "Loraine James")
        concert.room shouldBe "Kuppelhalle"
        concert.artists.map { it.stage }.distinct() shouldContainExactly listOf(null)
    }

    @Test
    fun `scrape gives an event with no lineup its hall`() {
        val exhibitions = august.filter { it.eventType == EventType.EXHIBITION.name }

        exhibitions.all { it.artists.isEmpty() } shouldBe true
        exhibitions.mapNotNull { it.room }.toSet() shouldBe setOf("Betonhalle", "Atelier 2+3", "Kuppelhalle", "Kuppelhalle, Ateliers 2+3")
    }

    @Test
    fun `scrape leaves detail-page fields unset - they are merged in by the importer`() {
        val concert = august.first { it.sourceId == "silent_green:2026-08-02-htrk" }

        concert.doorsTime.shouldBeNull()
        concert.description.shouldBeNull()
        concert.imageUrl.shouldBeNull()
    }

    @Test
    fun `scrape stores no prices or genre - the venue publishes neither`() {
        august.all { it.pricePresale == null && it.priceBoxOffice == null && it.priceNote == null } shouldBe true
        august.all { it.genre == null } shouldBe true
    }

    @Test
    fun `scrape lists a multi-day run once per open day, sharing its detail page but not its sourceId`() {
        val exhibition = august.filter { it.sourceUrl.endsWith("/bjoern-melhus-lost-in-finity") }

        exhibition shouldHaveSize 23
        exhibition.map { it.title }.distinct() shouldContainExactly listOf("Bjørn Melhus: LOST IN FINITY")
        exhibition.map { it.sourceId }.distinct() shouldHaveSize exhibition.size
        exhibition.first().sourceId shouldBe "silent_green:2026-08-01-bjoern-melhus-lost-in-finity"
        exhibition.all { it.eventType == EventType.EXHIBITION.name } shouldBe true
    }

    @Test
    fun `scrape reads the end a row prints after its start, and none where it prints only a start`() {
        // 18 October 2026: "15:00 - 19:00"; the month's other end cell is a guided tour, which is dropped (#3580).
        val october = parse("silentgreen-month-october.html", "https://www.silent-green.net/programm/2026/10")
        val kantine = october.single { it.sourceId == "silent_green:2026-10-18-kantine-musik-6" }

        kantine.startTime shouldBe LocalTime.of(15, 0)
        kantine.endDate shouldBe LocalDate.of(2026, 10, 18)
        kantine.endTime shouldBe LocalTime.of(19, 0)
        october.filter { it.endTime != null }.map { it.sourceId } shouldContainExactly listOf(kantine.sourceId)
        october.filter { it.endTime == null }.all { it.endDate == null } shouldBe true
        // The exhibition days print their opening hours; the run fold drops the clock (ADR-029).
        august.filter { it.endTime != null }.map { it.endTime }.distinct() shouldContainExactly listOf(LocalTime.of(20, 0))
    }

    @Test
    fun `scrape takes the year from the month heading and the day and month from the row`() {
        september.map { it.eventDate }.distinct().all { it.year == 2026 && it.monthValue == 9 } shouldBe true
        september.first().eventDate shouldBe LocalDate.of(2026, 9, 2)
    }

    @Test
    fun `scrape drops the calendar's tx_news query parameters from the detail link`() {
        august.all { !it.sourceUrl.contains('?') } shouldBe true
    }

    @Test
    fun `scrape ranks a multi-format category label by strength, not by the order the venue writes it`() {
        // "Panel, Lesung, Festival, Konzert" is the festival it says it is …
        august.first { it.title == "Pop-Kultur Festival 2026" }.eventType shouldBe EventType.FESTIVAL.name
        // … "Konzert, Ausstellung" is the exhibition opening, whose live-set names must not become artists …
        val opening = august.first { it.sourceUrl.endsWith("-feat-pole-jakojako-ruben-nsue-sunroof-nicolas-bougaeiff") }
        opening.eventType shouldBe EventType.EXHIBITION.name
        opening.artists.shouldHaveSize(0)
        // … "Artist-Talk, Filmvorführung" is a screening, and "Filmvorführung, Konzert" a film concert.
        august.first { it.title.endsWith("THE BEGINNING OF THE END") }.eventType shouldBe EventType.SCREENING.name
        september.first { it.title.startsWith("Filmkonzert:") }.eventType shouldBe EventType.SCREENING.name
    }

    @Test
    fun `types one night a festival bills under its name by its next label, a concert without one`() {
        // The CTM 2027 programme at silent green, with its labels.
        silentGreenEventType("Festival, Konzert", "CTM 2027: Eröffnungskonzert") shouldBe EventType.CONCERT.name
        silentGreenEventType("Festival, Konzert", "CTM 2027: Methoding") shouldBe EventType.CONCERT.name
        silentGreenEventType("Festival", "CTM 2027: Echoing") shouldBe EventType.CONCERT.name
        // A night labelled as an exhibition too is the exhibition.
        silentGreenEventType("Festival, Ausstellung", "CTM 2027: In Listening") shouldBe EventType.EXHIBITION.name
    }

    @Test
    fun `bills a festival night's acts from the sub-line, one or more per line, never a work title (#6840)`() {
        // The saved January 2027 page, 2026-12-18: the CTM 2027 nights, each act a headliner.
        val january = parse("silentgreen-month-january-ctm.html", "https://www.silent-green.net/programm/2027/1")
        val acts = january.filter { it.title.startsWith("CTM 2027:") }.associate { night -> night.title to night.artists.map { it.name } }

        acts shouldBe
            mapOf(
                // `Rian Treanor with Rotherham Sight & Sound` over `Polygonia, Simon Popp`: the partner after `with` stays whole.
                "CTM 2027: Eröffnungskonzert" to listOf("Rian Treanor", "Rotherham Sight & Sound", "Polygonia", "Simon Popp"),
                // `Mariana Carrilho »Flor Do Ibo«` over `Hanne Lippard & Renato Grieco »Today’s Special«`.
                "CTM 2027: Methoding" to listOf("Mariana Carrilho", "Hanne Lippard", "Renato Grieco"),
                // `Pedro Oliveira »The Devil Can’t Copy«` over `Zara Julius, Larissa Johnson, Gugulethu Duma »After Pneuma«`.
                "CTM 2027: In Listening" to listOf("Pedro Oliveira", "Zara Julius", "Larissa Johnson", "Gugulethu Duma"),
                "CTM 2027: Colliding" to listOf("Bilawa Respati", "Karina Utomo", "Süräle", "Dis Fig"),
                // `Spatial Audio Experimentation Lab Finale mit Sound Practice Research & Lab Fellows` describes a programme.
                "CTM 2027: Echoing" to emptyList()
            )
        january
            .filter { it.title.startsWith("CTM 2027:") }
            .flatMap { it.artists }
            .map { it.role }
            .distinct() shouldBe listOf(ArtistRole.HEADLINER)
        // The stored subtitle is the sub-line as before, its lines joined.
        january.first { it.title == "CTM 2027: Methoding" }.subtitle shouldBe "Mariana Carrilho »Flor Do Ibo« Hanne Lippard & Renato Grieco »Today’s Special«"
    }

    @Test
    fun `bills no act from the sub-line of a festival's day, a non-concert night or a credit line`() {
        val lines = listOf("Hanne Lippard & Renato Grieco »Today’s Special«")
        silentGreenArtists("Pop-Kultur 2026: Tag 2", EventType.FESTIVAL.name, lines.single(), lines).shouldBeEmpty()
        silentGreenArtists("CTM 2027: In Listening", EventType.EXHIBITION.name, lines.single(), lines).shouldBeEmpty()
        silentGreenArtists("CTM 2027: Methoding", EventType.CONCERT.name, "CTM & silent green präsentieren").shouldBeEmpty()
        // A long name stays whole, and a line of work titles only bills nobody.
        silentGreenArtists(
            "CTM 2027: Methoding",
            EventType.CONCERT.name,
            subLines = listOf("The Very Long Name Of An Ensemble For Adventurous Music And Art Berlin", "»Only A Work«")
        ).map { it.name } shouldBe listOf("The Very Long Name Of An Ensemble For Adventurous Music And Art Berlin")
    }

    @Test
    fun `keeps the festival itself, its days and its tickets a festival`() {
        silentGreenEventType("Festival", "A MAZE. / Berlin 2027 – 16th International Games and Playful Media Festival") shouldBe
            EventType.FESTIVAL.name
        silentGreenEventType("Panel, Lesung, Festival, Konzert", "Pop-Kultur Festival 2026") shouldBe EventType.FESTIVAL.name
        silentGreenEventType("Festival, Ausstellung", "FAB Dimensional 2026 – Animation Expanded") shouldBe EventType.FESTIVAL.name
        silentGreenEventType("Festival, Konzert", "Pop-Kultur 2026: Tag 2") shouldBe EventType.FESTIVAL.name
        silentGreenEventType("Festival, Konzert", "CTM 2027: Festivalpass") shouldBe EventType.FESTIVAL.name
        silentGreenEventType("Festival", "Frohes Fest: das Festival für Literatur & Politik") shouldBe EventType.FESTIVAL.name
        // Without the label the title alone types nothing as a festival here.
        silentGreenEventType("Konzert", "Psychic Liberation Night: Niloofar Asghary + Júlia Koffler") shouldBe EventType.CONCERT.name
    }

    @Test
    fun `scrape maps the venue's own spoken-word labels`() {
        september.first { it.title.startsWith("Buchpremiere GAVDOS") }.eventType shouldBe EventType.READING.name
        september.first { it.title.startsWith("Ilona Hartmann") }.eventType shouldBe EventType.READING.name
        august.first { it.title.contains("DEADLY FRUITS") }.eventType shouldBe EventType.READING.name
    }

    @Test
    fun `scrape files an uncategorised row as OTHER rather than presuming a concert`() {
        val sommerfest = august.first { it.title == "silent green Sommerfest 2026" }

        sommerfest.eventType shouldBe EventType.OTHER.name
        sommerfest.artists.shouldHaveSize(0)
    }

    @Test
    fun `scrape drops the uncategorised guided tours, which are out of scope`() {
        // The September page lists `Historische Führungen` with no category (#2831).
        september.none { it.title.startsWith("Historische Führung") } shouldBe true
        isSilentGreenTour(null, "Historische Führung") shouldBe true
        isSilentGreenTour("Konzert", "Historische Führung") shouldBe false
        isSilentGreenTour(null, "Uraufführung: Requiem") shouldBe false
    }

    @Test
    fun `scrape reads the credit line as promoters, splitting only on comma and ampersand`() {
        val event = september.first { it.title == "Curbside Lambsear" }

        // "silent green, Mansions and Millions & Puschen präsentieren" — the label's own "and" is not a separator.
        event.promoters shouldContainExactly listOf("silent green", "Mansions and Millions", "Puschen")
        event.subtitle.shouldBeNull()
    }

    @Test
    fun `keeps a genuine sub-line as the subtitle, and a credit line as promoters only`() {
        // The fixture's one genuine sub-line belongs to a congress, which is dropped (#2833).
        silentGreenSubtitle("Zukunft. Sicher. Gestalten.") shouldBe "Zukunft. Sicher. Gestalten."
        silentGreenPresenters("Zukunft. Sicher. Gestalten.").shouldHaveSize(0)
        silentGreenSubtitle("silent green präsentiert").shouldBeNull()
    }

    @Test
    fun `scrape drops the conferences, by their sole Konferenz label or a title that names one`() {
        // `Zia Kongress` and `ZEIT WISSEN Kongress` carry only `Konferenz`, EVENT_SCOPE.md §3.3 (#2833).
        september.none { it.title.contains("Kongress") } shouldBe true
        isSilentGreenConference("Konferenz", "Zia Kongress", null) shouldBe true
        isSilentGreenConference(null, "Berlin International Tea Conference 2026 – VOICES OF TEA", null) shouldBe true
        isSilentGreenConference("Panel, Lesung, Festival, Konzert", "Pop-Kultur Festival", null) shouldBe false
    }

    @Test
    fun `scrape strips the host and series that lead a title from the derived artists only`() {
        val hosted = september.first { it.title == "hub pres. Doorman + Franco Franco" }
        hosted.artists.map { it.name } shouldContainExactly listOf("Doorman", "Franco Franco")
        // An act presenting its own project keeps the act; the venue presenting a programme keeps the programme (#1581).
        september.first { it.title == "Burnt Friedman pres. Secret Rhythms" }.artists.map { it.name } shouldContainExactly
            listOf("Burnt Friedman")
        august.first { it.title == "silent green pres. Mutant Radio Sessions" }.artists.map { it.name } shouldContainExactly
            listOf("Mutant Radio Sessions")

        val series = september.first { it.title.startsWith("15 YEARS zweikommasieben") }
        series.artists.map { it.name } shouldContainExactly listOf("Anna Homler", "Steven Warwick", "zweikommasieben DJs")

        // A colon with a single name after it is a programme title, not a series and its act, and the row bills
        // nobody else, so it bills nobody (#3415).
        august.first { it.title == "The I in the Mirror: Reflection" }.artists.shouldBeEmpty()
    }

    @Test
    fun `scrape reads a sold-out annotation as the flag and strips it from the title`() {
        val soldOut = september.first { it.eventDate == LocalDate.of(2026, 9, 26) }

        soldOut.title shouldBe "Current 93 – Sonic Morgue"
        soldOut.soldOut shouldBe true
        september.first { it.eventDate == LocalDate.of(2026, 9, 27) }.soldOut shouldBe false
    }

    @Test
    fun `scrape returns nothing for a month with no programme`() {
        parse("silentgreen-month-empty.html", emptyUrl).shouldHaveSize(0)
    }

    @Test
    fun `types a festival title the calendar lists on several days under one page as the festival, and a night as a concert`() {
        // Events 19931 to 19934: transmediale's four days share one page. The CTM night has a page of its own.
        fun row(
            date: String,
            slug: String,
            title: String
        ) = """<div class="eventList-day"><div class="eventList-event">
            <div class="eventList-event-datetime"><div class="eventList-event-date">$date</div></div>
            <div class="eventList-event-catloc"><span class="eventList-event-cat">Festival</span></div>
            <div class="eventList-event-title"><a href="/programm/detail/$slug?tx_news_pi1%5Bday%5D=1"><h3>$title</h3></a></div>
            </div></div>"""
        val transmediale = "transmediale 2027: RFC 40 groundstates"
        val html =
            "<div id='calendar-timeline'><ul><li class='current-month'>Januar 2027</li></ul></div>" +
                row("So 24.01.", "ctm-2027-echoing", "CTM 2027: Echoing") +
                row("Do 28.01.", "transmediale-rfc-40-groundstates", transmediale) +
                row("Fr 29.01.", "transmediale-rfc-40-groundstates", transmediale)

        val events = scraper.scrape(Jsoup.parse(html, emptyUrl), emptyUrl)

        events.map { it.title to it.eventType } shouldContainExactly
            listOf(
                "CTM 2027: Echoing" to EventType.CONCERT.name,
                transmediale to EventType.FESTIVAL.name,
                transmediale to EventType.FESTIVAL.name
            )
        silentGreenEventType("Festival", transmediale) shouldBe EventType.CONCERT.name
        silentGreenEventType("Festival", transmediale, onSeveralDays = true) shouldBe EventType.FESTIVAL.name
        silentGreenEventType("Festival, Ausstellung", "CTM 2027: In Listening", onSeveralDays = true) shouldBe EventType.EXHIBITION.name
    }

    @Test
    fun `scrape returns nothing when the month heading cannot be read`() {
        val document = Jsoup.parse("<html><body><div class='eventList-day'><div class='eventList-event'></div></div></body></html>", augustUrl)

        scraper.scrape(document, augustUrl).shouldHaveSize(0)
    }
}
