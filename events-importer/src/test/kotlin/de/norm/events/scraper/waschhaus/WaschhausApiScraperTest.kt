package de.norm.events.scraper.waschhaus

import de.norm.events.event.ArtistRole
import de.norm.events.event.EventFeature
import de.norm.events.event.EventType
import de.norm.events.scraper.fixtureText
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.LocalTime

/** Unit tests for [WaschhausApiScraper], against a saved response of the event list route. */
class WaschhausApiScraperTest {
    private val events = WaschhausApiScraper().scrape(fixtureText("waschhaus/waschhaus-events.json"))

    private fun event(id: Int) = events.single { it.sourceId == "waschhaus:$id" }

    private fun features(id: Int) = event(id).features.map { it.feature }

    @Test
    fun `the saved response holds 120 events, of which the other houses, the participation formats and the ceremony are dropped`() {
        events shouldHaveSize 98
        events.map { it.title } shouldContain "The Notwist"
        events.filter { it.title.startsWith("Winterzirkus: Perfect Timing") }.shouldBeEmpty()
        events.filter { it.title == "Pong Turnier" }.shouldBeEmpty()
        events.filter { it.title == "drum klub" }.shouldBeEmpty()
        events.filter { it.title == "JugendFEIER 2027" }.shouldBeEmpty()
    }

    @Test
    fun `a concert is read in Berlin time with its doors, room, poster, shop and headliner`() {
        val notwist = event(6495)

        notwist.title shouldBe "The Notwist"
        notwist.subtitle shouldBe "News from Planet Zombie Tour"
        notwist.eventType shouldBe EventType.CONCERT.name
        notwist.typeIsFallback shouldBe false
        notwist.eventDate shouldBe LocalDate.of(2027, 1, 13)
        notwist.doorsTime shouldBe LocalTime.of(19, 0)
        notwist.startTime shouldBe LocalTime.of(20, 0)
        notwist.endDate.shouldBeNull()
        notwist.room shouldBe "Arena"
        notwist.imageUrl shouldBe "https://www.waschhaus.de/web/image/event.event/6495/image_1024"
        notwist.sourceUrl shouldBe "https://www.waschhaus.de/veranstaltungen/the-notwist-13-01-2027"
        notwist.ticketUrl shouldBe "https://t.rausgegangen.de/tickets/the-notwist-news-from-planet-zombie-tour"
        notwist.soldOut shouldBe false
        notwist.artists.map { it.name to it.role } shouldBe listOf("The Notwist" to ArtistRole.HEADLINER)
    }

    @Test
    fun `a night the list links to no shop, written as false, has no ticket link`() {
        event(6639).ticketUrl.shouldBeNull()
    }

    @Test
    fun `a support line in the subtitle bills the support act`() {
        event(6435).artists.map { it.name to it.role } shouldBe
            listOf("Hotel Rimini" to ArtistRole.HEADLINER, "Adrian Artmann" to ArtistRole.SUPPORT)
    }

    @Test
    fun `an open-air title bills the act without the room`() {
        event(6579).artists.map { it.name } shouldBe listOf("WANDA")
        event(6579).room shouldBe "Open Air"
    }

    @Test
    fun `a night past midnight keeps no end, and a night in several rooms names none`() {
        val bounce = event(6603)

        bounce.eventType shouldBe EventType.PARTY.name
        bounce.endDate.shouldBeNull()
        bounce.endTime.shouldBeNull()
        bounce.room.shouldBeNull()
    }

    @Test
    fun `the sold-out flag is read`() {
        event(6358).soldOut shouldBe true
    }

    @Test
    fun `Wort+ is comedy, but a slam, a reading and a talk billed by its Thema are readings`() {
        event(6346).eventType shouldBe EventType.COMEDY.name
        event(6658).eventType shouldBe EventType.READING.name
        event(6610).eventType shouldBe EventType.READING.name
        event(6378).eventType shouldBe EventType.READING.name
        event(6275).eventType shouldBe EventType.READING.name
    }

    @Test
    fun `a family show and a school performance are marked for children, and a teenage party is not`() {
        features(6278) shouldBe listOf(EventFeature.FOR_CHILDREN)
        event(6278).eventType shouldBe EventType.SHOW.name
        event(6278).typeIsFallback shouldBe true
        features(6558) shouldBe listOf(EventFeature.FOR_CHILDREN)
        features(6599).shouldBeEmpty()
    }

    @Test
    fun `a party row titled as a festival is a festival (events 17915 and 17916)`() {
        val renamed = fixtureText("waschhaus/waschhaus-events.json").replace("ROAD TO HAVELBEATS", "Havelbeats Festival 2027")
        val festival = WaschhausApiScraper().scrape(renamed).single { it.sourceId == "waschhaus:6624" }

        festival.eventType shouldBe EventType.FESTIVAL.name
        event(6626).eventType shouldBe EventType.PARTY.name
    }

    @Test
    fun `an interactive night is comedy as improv, a concert as a sing-along, or takes its type from its words`() {
        listOf(6439, 6580).forEach { event(it).eventType shouldBe EventType.COMEDY.name }
        listOf(6615, 6616, 6534, 6639).forEach {
            event(it).eventType shouldBe EventType.CONCERT.name
            event(it).typeIsFallback shouldBe false
            event(it).artists.shouldBeEmpty()
        }
        event(6529).eventType shouldBe EventType.QUIZ.name
        event(6529).typeIsFallback shouldBe true
    }

    @Test
    fun `no interactive night stays other`() {
        events.filter { it.eventType == EventType.OTHER.name }.map { it.title }.shouldBeEmpty()
    }

    @Test
    fun `a run of a day or more keeps its end`() {
        val run =
            WaschhausApiScraper()
                .scrape(
                    """{"result":{"events":[{"id":1,"name":"Kunst im Kunstraum","date_begin":"2027-01-09 14:00:00",
                  "date_end":"2027-02-20 17:00:00","location":"Kunstraum","event_type":{"name":"Ausstellung"},
                  "url":"/veranstaltungen/kunst"}]}}"""
                ).single()

        run.eventType shouldBe EventType.EXHIBITION.name
        run.endDate shouldBe LocalDate.of(2027, 2, 20)
        run.endTime shouldBe LocalTime.of(18, 0)
    }

    @Test
    fun `a page and a poster with a non-ASCII letter are fetched escaped, and the id stays the key (FJØRT)`() {
        val fjoert =
            WaschhausApiScraper()
                .scrape(
                    """{"result":{"events":[{"id":1,"name":"FJØRT","date_begin":"2027-01-27 22:45:00",
                  "event_type":{"name":"Konzert"},"url":"/veranstaltungen/fjørt-27-01-2027-23-45",
                  "image_url":"/web/image/fjørt.jpg"}]}}"""
                ).single()

        fjoert.title shouldBe "FJØRT"
        fjoert.sourceUrl shouldBe "https://www.waschhaus.de/veranstaltungen/fj%C3%B8rt-27-01-2027-23-45"
        fjoert.imageUrl shouldBe "https://www.waschhaus.de/web/image/fj%C3%B8rt.jpg"
        fjoert.sourceId shouldBe "waschhaus:1"
    }

    @Test
    fun `an empty or broken response gives no events`() {
        WaschhausApiScraper().scrape("""{"result":{"events":[],"has_more":false}}""").shouldBeEmpty()
        WaschhausApiScraper().scrape("<html>").shouldBeEmpty()
    }

    @Test
    fun `the next offset is read only while the response has more`() {
        waschhausNextOffset(fixtureText("waschhaus/waschhaus-events.json")) shouldBe 120
        waschhausNextOffset("""{"result":{"events":[],"next_offset":155,"has_more":false}}""").shouldBeNull()
    }
}
