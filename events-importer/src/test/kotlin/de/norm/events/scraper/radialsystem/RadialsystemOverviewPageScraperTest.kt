package de.norm.events.scraper.radialsystem

import de.norm.events.event.EventFeature
import de.norm.events.event.EventStatus
import de.norm.events.event.EventType
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldStartWith
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.LocalTime

class RadialsystemOverviewPageScraperTest {
    private val url = "https://www.radialsystem.de/de/programm/programm/"
    private val scraper = RadialsystemOverviewPageScraper()
    private val upcoming = scraper.scrape(fixtureDocument("radialsystem/radialsystem-overview.html", url), url)
    private val year = scraper.scrape(fixtureDocument("radialsystem/radialsystem-2026.html", "$url?year=2026"), url)

    @Test
    fun `reads one row per performance`() {
        upcoming shouldHaveSize 18
        upcoming.map { it.sourceId }.toSet() shouldHaveSize 18
        upcoming.all { it.sourceId.startsWith("radialsystem:") } shouldBe true
    }

    @Test
    fun `reads a performance with its room, text, poster and ticket link`() {
        val event = upcoming.single { it.sourceId == "radialsystem:architecture-of-trust-2026-12-03-2000" }

        event.title shouldBe "Architecture of Trust"
        event.subtitle shouldBe "Musiktheater von NICO AND THE NAVIGATORS über brüchige Gewissheiten"
        event.eventType shouldBe EventType.SHOW.name
        event.typeIsFallback shouldBe false
        event.eventDate shouldBe LocalDate.of(2026, 12, 3)
        event.startTime shouldBe LocalTime.of(20, 0)
        event.room shouldBe "Halle"
        event.description!! shouldStartWith "Mit ihrer neuen Produktion präsentieren NICO AND THE NAVIGATORS"
        event.imageUrl shouldBe
            "https://www.radialsystem.de/site/assets/files/12270/02_architecture_of_trust_c_dieter_hartwig_bearbeitung_natn_presse.1000x0.jpg"
        event.sourceUrl shouldBe "https://www.radialsystem.de/de/veranstaltungen/architecture-of-trust/?date=1796324400"
        event.ticketUrl shouldBe "https://pretix.eu/radialsystem/navitr/"
        event.status shouldBe EventStatus.SCHEDULED.name
        event.soldOut shouldBe false
        event.artists.shouldBeEmpty()
    }

    @Test
    fun `keeps two starts on one day apart`() {
        upcoming.filter { it.title == "Zweiland" && it.eventDate == LocalDate.of(2026, 12, 13) }.map { it.startTime } shouldBe
            listOf(LocalTime.of(16, 0), LocalTime.of(20, 0))
    }

    @Test
    fun `drops a workshop and keeps a talk as a reading`() {
        year.none { it.title.startsWith("Rehearsing Invisible Heritage") } shouldBe true
        year.none { it.title == "UNEXPECTED LESSONS 2: Dabke-Workshop" } shouldBe true
        year.none { it.title.startsWith("Yoggaton") } shouldBe true
        year.first { it.title == "Talks on Curatorial and Artistic Practice: Marie Rosenkranz" }.eventType shouldBe EventType.READING.name
    }

    @Test
    fun `bills the acts of a festival concert from its title`() {
        val event = year.single { it.title == "Sarah Davachi // Ellen Arkbro" }

        event.eventType shouldBe EventType.CONCERT.name
        event.artists.map { it.name } shouldBe listOf("Sarah Davachi", "Ellen Arkbro")
    }

    @Test
    fun `leaves out a bill part that describes a set`() {
        year.single { it.title.startsWith("feeo // ") }.artists.map { it.name } shouldBe listOf("feeo", "Kara-Lis Coverdale")
    }

    @Test
    fun `bills no act for a concert titled by a work or named by an ensemble`() {
        year.single { it.title == "Volker Heyn: TRANSFER" }.artists.shouldBeEmpty()
        year.first { it.title == "Stefanie Egedy: Sonic Energetics" }.artists.shouldBeEmpty()
    }

    @Test
    fun `folds the days of an exhibition into one run`() {
        val run = year.single { it.title == "Recuperar la oscuridad para recuperarlo todo" }

        run.eventType shouldBe EventType.EXHIBITION.name
        run.sourceId shouldBe "radialsystem:recuperar-la-oscuridad-para-recuperarlo-todo"
        run.endDate!!.isAfter(run.eventDate) shouldBe true
    }

    @Test
    fun `marks a family format for children`() {
        year
            .filter { it.title == "Voyager 1" }
            .all { event -> event.features.any { it.feature == EventFeature.FOR_CHILDREN } } shouldBe true
    }

    @Test
    fun `drops a festival pointer beside the festival's own events and keeps one that stands alone`() {
        year.none { it.title == "CTM Festival 2026" } shouldBe true
        val ultraschall = year.filter { it.title == "Ultraschall Berlin 2026" }
        ultraschall shouldHaveSize 3
        ultraschall.all { it.eventType == EventType.FESTIVAL.name } shouldBe true
    }

    @Test
    fun `reads a free night`() {
        year.any { it.free } shouldBe true
    }

    @Test
    fun `types by the venue's tags`() {
        RadialsystemOverviewPageScraper.eventType(listOf("konzert", "performance")) shouldBe EventType.CONCERT
        RadialsystemOverviewPageScraper.eventType(listOf("performance / tanz", "musik")) shouldBe EventType.SHOW
        RadialsystemOverviewPageScraper.eventType(listOf("musik")) shouldBe EventType.CONCERT
        RadialsystemOverviewPageScraper.eventType(listOf("film")) shouldBe EventType.SCREENING
        RadialsystemOverviewPageScraper.eventType(emptyList()) shouldBe EventType.SHOW
    }

    @Test
    fun `names a festival by the words its events quote`() {
        RadialsystemOverviewPageScraper.festivalKey("CTM Festival 2026") shouldBe "ctm"
        RadialsystemOverviewPageScraper.festivalKey("Heroines of Sound 2026") shouldBe "heroines of sound"
        RadialsystemOverviewPageScraper.festivalKey("CTM Festival 2027: Process...ing") shouldBe "ctm"
        RadialsystemOverviewPageScraper.festivalKey("UNEXPECTED LESSONS 7: Knowledge Systems in Music") shouldBe "unexpected lessons 7"
    }

    @Test
    fun `drops a festival pointer whose title carries a motto beside an event of the festival, as event 16880`() {
        val events =
            calendar(
                row("CTM Festival 2027: Process...ing", "Festival for Adventurous Music & Art", "/de/festivals/ctm-festival-2027/", listOf("Konzerte")),
                row("CTM 2027: The Time Between Us", "Stefan Schultze Distributed Ensemble", "/de/veranstaltungen/the-time-between-us/", listOf("Konzert"))
            )

        events.map { it.title } shouldBe listOf("CTM 2027: The Time Between Us")
    }

    @Test
    fun `types a lecture performance and a presentation as a talk, and a listening session as no type`() {
        val events =
            calendar(
                row("UNEXPECTED LESSONS 7: Cosmosonoridades", "Lecture Performance mit Dr. A und B", "/de/veranstaltungen/a/", listOf("Lesung", "Performance")),
                row("CTM 2027: Open Process...ing", "Präsentationen & Performances", "/de/veranstaltungen/b/", listOf("Gespräch", "Performance", "Musik")),
                row("UNEXPECTED LESSONS 7: Where Are Those Songs", "Listening Session mit C", "/de/veranstaltungen/c/", listOf("Musik")),
                row("Album", "Album-Präsentation", "/de/veranstaltungen/d/", listOf("Konzert"))
            )

        events.map { it.eventType } shouldBe
            listOf(EventType.READING.name, EventType.READING.name, EventType.OTHER.name, EventType.CONCERT.name)
        events.none { it.typeIsFallback } shouldBe true
    }

    @Test
    fun `drops the Berlinale's talent programme as a conference, as event 16894`() {
        calendar(row("Berlinale Talents 2027", "Beyond Words", "/de/festivals/berlinale-talents-2027/", listOf("Gespräch", "Film", "Festival")))
            .shouldBeEmpty()
    }

    @Test
    fun `drops a series' tea and resting room, which performs nothing, as event 16870`() {
        calendar(row("UNEXPECTED LESSONS 6: LA PALABRE Space", "Tea, Reading & Resting Room", "/de/veranstaltungen/la-palabre/", listOf("Lesung")))
            .shouldBeEmpty()
    }

    @Test
    fun `reads a start the page prints from a clock on, as event 16877`() {
        val events =
            calendar(
                row("Ultraschall Berlin 2027", "Festival", "/de/veranstaltungen/ultraschall-berlin-2027/", listOf("Konzert"), "ab 20:00 Uhr"),
                row("Ultraschall Berlin 2027", "Festival", "/de/veranstaltungen/ultraschall-berlin-2027/", listOf("Konzert"), "from 18:00 h")
            )

        events.map { it.startTime } shouldBe listOf(LocalTime.of(20, 0), LocalTime.of(18, 0))
    }

    @Test
    fun `keys each English row's text by the German row's sourceId, reading the English start time`() {
        val englishUrl = "https://www.radialsystem.de/en/programm/programm/"
        val english = scraper.descriptions(fixtureDocument("radialsystem/radialsystem-overview-en.html", englishUrl))

        english.keys shouldBe upcoming.map { it.sourceId }.toSet()
        // On 2026-12-01 the venue had translated 4 of the 18 texts; the others repeat the German.
        upcoming.count { english[it.sourceId] != it.description } shouldBe 4
    }

    private fun calendar(vararg rows: String) = scraper.scrape(Jsoup.parse("<html><body>${rows.joinToString("")}</body></html>", url), url)

    /** One calendar row in the venue's markup, on 2027-01-27. */
    private fun row(
        title: String,
        subtitle: String,
        page: String,
        tags: List<String>,
        start: String = "19:00 Uhr"
    ): String =
        """<div class="wrapper"><div class="event-list-entry">
        <div class="columns the-date"><a href="$page?date=1"><div class="to-desktop"><p class="dateblock">
        <span class="mday">27</span> <span class="month">01</span> <span class="year">2027</span><br>
        <span class="special">$start</span> <span class="location">Halle</span></p></div></a></div>
        <div class="columns the-format"><p>${tags.joinToString("") { "<span class=\"tag\">$it</span>" }}</p></div>
        <div class="columns the-name"><a href="$page?date=1"><h1>$title</h1><h6>$subtitle</h6></a></div>
        </div></div>"""

    @Test
    fun `returns nothing for a page without a calendar`() {
        scraper.scrape(Jsoup.parse("<html><body></body></html>", url), url).shouldBeEmpty()
    }
}
