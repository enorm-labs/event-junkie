package de.norm.events.scraper.urania

import de.norm.events.event.EventStatus
import de.norm.events.event.EventType
import de.norm.events.scraper.AcceptedLimitations
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.detectSpokenLanguages
import de.norm.events.scraper.fixtureDocument
import de.norm.events.scraper.isForChildren
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldStartWith
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.LocalTime

/** Parses a snapshot of the Urania's `/kalender-externe-events/` page of 2027-01-02. */
class UraniaOtherOrganisersPageScraperTest {
    private val pageUrl = "https://www.urania.de/kalender-externe-events/"

    private val events: List<ScrapedEvent> by lazy {
        UraniaOtherOrganisersPageScraper().scrape(fixtureDocument("urania/urania-kalender-externe-events.html", pageUrl), pageUrl)
    }

    private fun titled(title: String) = events.filter { it.title == title }

    private fun item(
        title: String,
        format: String
    ) = UraniaOtherOrganisersPageScraper().scrape(
        Jsoup.parse(
            """<div class="c-event-calendar_day js-day" data-day="28-so-02-2027"><div class="c-event-calendar-item js-calendar-event-item">
            <div class="c-event-calendar-item_time"><span>16:00 Uhr</span></div><a class="c-event-calendar-item_content" href="https://example.de/">
            <h3 class="o-h3">$title</h3><h6 class="o-h6">$format</h6></a></div></div>""",
            pageUrl
        ),
        pageUrl
    )

    @Test
    fun `reads every date, each with its clock and its own id`() {
        events shouldHaveSize 43
        events.map { it.sourceId }.distinct() shouldHaveSize 43
        events.filter { it.startTime == null }.shouldBeEmpty()
    }

    @Test
    fun `maps an item to a row that links the calendar page and the shop, never the organiser's site`() {
        val priol = titled("Urban Priol").single()
        priol.eventDate shouldBe LocalDate.of(2027, 1, 22)
        priol.startTime shouldBe LocalTime.of(20, 0)
        priol.subtitle shouldBe "TILT! Der Jahresrückblick 2026"
        priol.sourceId shouldBe "urania:extern-2027-01-22-2000-urban-priol"
        priol.ticketUrl!! shouldStartWith "https://www.eventim.de/event/urban-priol"
        events.map { it.sourceUrl }.distinct() shouldBe listOf(pageUrl)
        // Nothing says whether a title is an act, so nobody is billed.
        events.flatMap { it.artists }.shouldBeEmpty()
    }

    @Test
    fun `keeps two showings on one day apart`() {
        titled("European Outdoor Film Tour 26/27 – EOFT").map { it.startTime } shouldBe listOf(LocalTime.of(15, 0), LocalTime.of(19, 0))
    }

    @Test
    fun `types a row by the format it names, else OTHER`() {
        mapOf(
            "European Outdoor Film Tour 26/27 – EOFT" to EventType.SCREENING,
            "BANFF – Mountain Film Festival World Tour 2027" to EventType.SCREENING,
            "Monchi-Jenseits der Brandmauer" to EventType.READING,
            "Ulle & Rick" to EventType.READING,
            "Vika Skladchikova" to EventType.COMEDY,
            "Mein Nussknacker" to EventType.SHOW,
            "Cinderella" to EventType.SHOW,
            "SIXX PAXX Dreams" to EventType.SHOW,
            "One Night of Dire Straits" to EventType.CONCERT,
            "Miss Allie" to EventType.OTHER,
            "KOKUBU – The Drums of Japan" to EventType.OTHER
        ).forEach { (title, type) -> withClue(title) { titled(title).map { it.eventType }.distinct() shouldBe listOf(type.name) } }
    }

    @Test
    fun `a cancelled night is stored as cancelled, without the notice, under the id it had before`() {
        val kids = events.single { "GALILEO KIDS" in it.title }
        kids.subtitle.shouldBeNull()
        kids.sourceId shouldBe item("GALILEO KIDS – Live on Tour", "Show").single().sourceId
        val stored = kids.toEventEntity(venueId = 1L, venueSlug = "urania", eventSourceId = 1L)
        stored.title shouldBe "GALILEO KIDS – Live on Tour"
        stored.status shouldBe EventStatus.CANCELLED.name
    }

    @Test
    fun `takes a language only from the row's own words, never the house's German`() {
        val stored = AcceptedLimitations.withHouseDefaults(EventSource.URANIA, events)
        stored.filter { it.houseLanguage != null }.shouldBeEmpty()

        fun spoken(title: String) =
            stored.first { it.title == title }.let { detectSpokenLanguages(it.title, it.subtitle, it.description, EventType.valueOf(it.eventType!!)).spoken }
        spoken("Vika Skladchikova") shouldBe listOf("ru")
        spoken("Heilung-Theaterstück mit Chulpan Khamatova und Julia Aug") shouldBe listOf("ru")
        // The vocabulary has no Ukrainian, so the play states none rather than German.
        spoken("Ich sehe, du interessierst dich für die Dunkelheit").shouldBeNull()
        spoken("KOKUBU – The Drums of Japan").shouldBeNull()
    }

    @Test
    fun `marks the ballet for children and drops a workshop`() {
        events.filter { it.isForChildren }.map { it.title }.distinct() shouldBe listOf("Mein Nussknacker")
        item("Ein Nachmittag im Garten", "Workshop im Urania-Garten").shouldBeEmpty()
    }
}
