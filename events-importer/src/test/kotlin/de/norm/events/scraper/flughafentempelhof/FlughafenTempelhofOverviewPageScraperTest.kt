package de.norm.events.scraper.flughafentempelhof

import de.norm.events.event.ArtistRole
import de.norm.events.event.EventType
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

class FlughafenTempelhofOverviewPageScraperTest {
    private val scraper = FlughafenTempelhofOverviewPageScraper(CLOCK)
    private val events = scraper.scrape(fixtureDocument("thf/thf-overview.html", BASE_URL), BASE_URL)

    @Test
    fun `keeps the concerts and the talk, once each, and drops fairs, tours and workshops`() {
        events.map { it.sourceId } shouldContainExactly
            listOf(
                "flughafen_tempelhof:chaos-resist-ein-abend-mit-antje-schrupp-und-katrin-roenicke",
                "flughafen_tempelhof:harry-styles-together-together",
                "flughafen_tempelhof:harry-styles-together-together-1",
                "flughafen_tempelhof:harry-styles-in-berlin-together-together-zusatzshow",
                "flughafen_tempelhof:harry-styles-in-berlin-together-together-107"
            )
    }

    @Test
    fun `reads a concert card into the act, its tour, the date and the start`() {
        val concert = events.single { it.sourceId == "flughafen_tempelhof:harry-styles-together-together" }

        concert.title shouldBe "Harry Styles"
        concert.subtitle shouldBe "Together, Together"
        concert.eventType shouldBe EventType.CONCERT.name
        concert.eventDate shouldBe LocalDate.of(2027, 7, 2)
        concert.startTime shouldBe LocalTime.of(19, 0)
        concert.sourceUrl shouldBe "https://www.thf-berlin.de/aktuelles/veranstaltungen/veranstaltung/harry-styles-together-together"
        concert.imageUrl.shouldNotBeNull() shouldBe
            "https://www.thf-berlin.de/fileadmin/_processed_/6/8/csm_2027_HarryStyles_Pressefoto_26a4285bf1.png"
        concert.artists.map { it.name to it.role } shouldContainExactly listOf("Harry Styles" to ArtistRole.HEADLINER)
    }

    @Test
    fun `files a talk as a reading and keeps its whole title`() {
        val talk = events.single { it.eventType == EventType.READING.name }

        talk.title shouldBe "Chaos & Resist: Ein Abend mit Antje Schrupp und Katrin Rönicke"
        talk.subtitle shouldBe null
        talk.eventDate shouldBe LocalDate.of(2027, 1, 28)
    }

    @Test
    fun `puts a card dated before today into next year`() {
        val html =
            """
            <div class="teaserCard"><span class="teaserCard-tag">Konzert</span>
            <span class="teaserCard-date">10.03.<br>20:00 Uhr</span>
            <h3><span class="teaserCard-title">Band</span></h3>
            <div class="teaserCard-cta"><a href="/aktuelles/veranstaltungen/veranstaltung/band">Mehr erfahren</a></div></div>
            """.trimIndent()

        scraper.scrape(Jsoup.parse(html, BASE_URL), BASE_URL).single().eventDate shouldBe LocalDate.of(2027, 3, 10)
    }

    @Test
    fun `de-shouts the act and drops the city, but keeps a mixed-case act as written`() {
        splitThfTitle("HARRY STYLES in Berlin: Together, Together", EventType.CONCERT.name) shouldBe ("Harry Styles" to "Together, Together")
        splitThfTitle("blink-182: World Tour", EventType.CONCERT.name) shouldBe ("blink-182" to "World Tour")
        splitThfTitle("Band ohne Tour", EventType.CONCERT.name) shouldBe ("Band ohne Tour" to null)
    }

    @Test
    fun `bills no act for a concert titled for its occasion, but keeps an act whose name only starts with the word`() {
        thfArtists("Neujahrskonzert des Ensembles APLHORN.BERLIN", null, EventType.CONCERT.name) shouldHaveSize 0
        thfArtists("Konzertchor Tempelhof", null, EventType.CONCERT.name).map { it.name } shouldContainExactly listOf("Konzertchor Tempelhof")
        thfArtists("Harry Styles", "Together, Together", EventType.CONCERT.name).map { it.name } shouldContainExactly listOf("Harry Styles")
    }

    @Test
    fun `a page without cards is an empty list`() {
        scraper.scrape(Jsoup.parse("<html></html>", BASE_URL), BASE_URL) shouldHaveSize 0
    }

    private companion object {
        const val BASE_URL = "https://www.thf-berlin.de/aktuelles/veranstaltungen"
        val CLOCK: Clock = Clock.fixed(Instant.parse("2026-12-15T10:00:00Z"), ZoneId.of("Europe/Berlin"))
    }
}
