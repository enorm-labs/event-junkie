package de.norm.events.scraper.planetarium

import de.norm.events.scraper.fixtureText
import de.norm.events.scraper.forChildrenPhrase
import de.norm.events.scraper.isForChildren
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.LocalTime

/** Unit tests for [PlanetariumApiScraper] against a cut of the two saved views. */
class PlanetariumApiScraperTest {
    private val scraper = PlanetariumApiScraper()

    private fun scrape(site: PlanetariumSite) = scraper.scrape(DATES, PAGES, BASE_URL, site)

    private fun titlesAt(site: PlanetariumSite) = scrape(site).map { it.event.title }.toSet()

    @Test
    fun `each house keeps its own dates in scope`() {
        scrape(PlanetariumSite.ZEISS_GROSSPLANETARIUM) shouldHaveSize 46
        scrape(PlanetariumSite.ARCHENHOLD_STERNWARTE) shouldHaveSize 25
        scrape(PlanetariumSite.WILHELM_FOERSTER_STERNWARTE).shouldBeEmpty()
        scrape(PlanetariumSite.PLANETARIUM_AM_INSULANER).shouldBeEmpty()
        scrape(PlanetariumSite.HELLEUM_II).shouldBeEmpty()
    }

    @Test
    fun `a date reads its production's page`() {
        val listing = scrape(PlanetariumSite.ZEISS_GROSSPLANETARIUM).single { it.event.title == "Kai Schumacher – Metamorphoses" }
        val event = listing.event

        listing.music shouldBe true
        event.subtitle shouldBe "Konzert"
        event.eventType shouldBe "SHOW"
        event.eventDate shouldBe LocalDate.of(2027, 2, 23)
        event.startTime shouldBe LocalTime.of(21, 0)
        event.endTime shouldBe LocalTime.of(22, 10)
        event.room shouldBe "Planetariumssaal"
        event.sourceUrl shouldBe "https://www.planetarium.berlin/veranstaltungen/kai-schumacher-metamorphoses"
        event.sourceId shouldBe "zeiss_grossplanetarium:16338"
        event.ticketUrl shouldBe "https://tickets.planetarium.berlin/Event/Detail?Event=16338"
        event.isForChildren shouldBe false
    }

    @Test
    fun `talks and audio plays are readings, and a show for children under ten is marked`() {
        val events = scrape(PlanetariumSite.ZEISS_GROSSPLANETARIUM).associateBy { it.event.title }

        events.getValue("Science Slam im Planetarium").event.eventType shouldBe "READING"
        events.getValue("Science Slam im Planetarium").music shouldBe false
        events.getValue("Die drei ??? und die Salztote").event.eventType shouldBe "READING"
        events.getValue("Die drei ??? und die Salztote").event.isForChildren shouldBe false
        events.getValue("Bébé Symphonique").music shouldBe true
        events.getValue("Bébé Symphonique").event.forChildrenPhrase shouldBe "Kinder & Familie"
        events.getValue("Mit Raketen zu Planeten").event.eventType shouldBe "SHOW"
        events.getValue("Mit Raketen zu Planeten").event.isForChildren shouldBe true
    }

    @Test
    fun `dome shows, films, workshops and observing are dropped`() {
        val zeiss = titlesAt(PlanetariumSite.ZEISS_GROSSPLANETARIUM)
        zeiss shouldNotContain "Sternstunde"
        zeiss shouldNotContain "Das NEINhorn"
        zeiss shouldNotContain "Yoga unterm Sternenhimmel"
        zeiss shouldNotContain "Aurora – Wunder des Nordlichts"

        val archenhold = titlesAt(PlanetariumSite.ARCHENHOLD_STERNWARTE)
        archenhold shouldNotContain "Nacht auf der Sternwarte"
        archenhold shouldNotContain "Wir bauen einen Mars-Rover"
        archenhold shouldNotContain "Weihnachtssterne basteln"
        scrape(PlanetariumSite.ARCHENHOLD_STERNWARTE).single { it.event.sourceId == "archenhold_sternwarte:15875" }.event.title shouldBe
            "Stups, die kleine Sternschnuppe"
    }

    @Test
    fun `the Insulaner hill's dates go to the dome or the observatory by room`() {
        val dates =
            """[{"field_event":"9","field_location_id":"4","field_deeplink_id":"1","field_event_time":"2027-05-01T19:00:00"},
               {"field_event":"8","field_location_id":"4","field_deeplink_id":"2","field_event_time":"2027-05-01T21:00:00"}]"""
        val pages =
            """[{"title":"Sternenmusik","langcode":"De","field_event":"9","field_location_id":"4","field_rooms":"Planetariumssaal",
                 "term_node_tid":"Planetarium, Musik","view_node":"/veranstaltungen/sternenmusik","field_age_limit":"0"},
               {"title":"Ein Vortrag","langcode":"De","field_event":"8","field_location_id":"4","field_rooms":"Sternwarte",
                 "term_node_tid":"Vorträge","view_node":"/veranstaltungen/ein-vortrag","field_age_limit":"12"}]"""

        scraper
            .scrape(dates, pages, BASE_URL, PlanetariumSite.PLANETARIUM_AM_INSULANER)
            .single()
            .event.title shouldBe "Sternenmusik"
        scraper
            .scrape(dates, pages, BASE_URL, PlanetariumSite.WILHELM_FOERSTER_STERNWARTE)
            .single()
            .event.title shouldBe "Ein Vortrag"
    }

    @Test
    fun `a date with no page, or one booked by phone, is read as the app reads it`() {
        val dates =
            """[{"field_event":"7","field_location_id":"1","field_deeplink_id":"3","field_event_time":"2027-05-01T19:00:00",
                 "field_no_online_tickets":"1","field_free_seats":"0"},
               {"field_event":"6","field_location_id":"1","field_deeplink_id":"4","field_event_time":"2027-05-01T21:00:00"}]"""
        val pages =
            """[{"title":"Hörspielnacht","langcode":"De","field_event":"7","field_location_id":"1","field_rooms":"Planetariumssaal",
                 "term_node_tid":"Hörspiele &amp; Lesungen","view_node":"/veranstaltungen/hoerspielnacht"},
               {"title":"Only English","langcode":"En","field_event":"6","field_location_id":"1","term_node_tid":"Musik",
                 "view_node":"/en/events/only-english"}]"""

        val event = scraper.scrape(dates, pages, BASE_URL, PlanetariumSite.ZEISS_GROSSPLANETARIUM).single().event

        event.title shouldBe "Hörspielnacht"
        event.ticketUrl.shouldBeNull()
        event.soldOut shouldBe true
    }

    @Test
    fun `the categories decide the scope`() {
        PlanetariumApiScraper.inScope(setOf("Planetarium", "Kita & Schule", "Wissenschaftstheater"), 12) shouldBe false
        PlanetariumApiScraper.inScope(setOf("Planetarium", "Kinder & Familie", "Wissenschaftstheater"), 10) shouldBe false
        PlanetariumApiScraper.inScope(setOf("Planetarium", "Kinder & Familie", "Wissenschaftstheater"), 7) shouldBe true
        PlanetariumApiScraper.inScope(setOf("Kinder & Familie", "Kino"), 5) shouldBe false
        PlanetariumApiScraper.inScope(setOf("Sternwarte", "Kinder & Familie"), 8) shouldBe false
        PlanetariumApiScraper.inScope(setOf("Planetarium", "Sternwarte", "Highlights & Konzerte"), 16) shouldBe true
        PlanetariumApiScraper.inScope(setOf("Planetarium", "Highlights & Konzerte", "Workshops & Kurse"), 12) shouldBe false
        PlanetariumApiScraper.inScope(setOf("Vorträge", "Wissenschaftstheater"), 14) shouldBe true
        PlanetariumApiScraper.inScope(setOf("Wissenschaftstheater"), 12) shouldBe true
        PlanetariumApiScraper.inScope(setOf("Planetarium"), 12) shouldBe false
    }

    private companion object {
        const val BASE_URL = "https://www.planetarium.berlin/tickets"
        val DATES = fixtureText("planetarium/planetarium-event-dates.json")
        val PAGES = fixtureText("planetarium/planetarium-event-pages.json")
    }
}
