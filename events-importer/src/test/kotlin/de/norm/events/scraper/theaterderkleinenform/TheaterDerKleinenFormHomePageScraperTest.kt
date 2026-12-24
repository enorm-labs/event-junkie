package de.norm.events.scraper.theaterderkleinenform

import de.norm.events.event.EventFeature
import de.norm.events.event.EventType
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.LocalTime

class TheaterDerKleinenFormHomePageScraperTest {
    private val baseUrl = "https://www.theater-der-kleinen-form.de/"
    private val scraper = TheaterDerKleinenFormHomePageScraper()
    private val events = scraper.scrape(fixtureDocument("theaterderkleinenform/tdkf-home.html", baseUrl), baseUrl)

    @Test
    fun `reads every public performance with its own id, as a show for children`() {
        events.size shouldBe 42
        events.map { it.sourceId }.toSet().size shouldBe events.size
        events.map { it.eventType }.toSet() shouldBe setOf(EventType.SHOW.name)
        events.all { event -> event.features.any { it.feature == EventFeature.FOR_CHILDREN } } shouldBe true
    }

    @Test
    fun `reads a sold-out house performance with its play page and age`() {
        val auguste = events.first { it.eventDate == LocalDate.of(2026, 12, 24) }

        auguste.title shouldBe "Weihnachtsgans Auguste"
        auguste.startTime shouldBe LocalTime.of(11, 0)
        auguste.soldOut shouldBe true
        auguste.ticketUrl shouldBe null
        auguste.sourceUrl shouldBe "https://www.theater-der-kleinen-form.de/auguste_stueckbeschreibung.htm"
        auguste.sourceId shouldBe "theater_der_kleinen_form:auguste-2026-12-24-1100"
        auguste.features.single().phrase shouldBe "ab 3 Jahre"
    }

    @Test
    fun `skips a performance for Kita and school groups only`() {
        events.none { it.eventDate == LocalDate.of(2027, 1, 14) } shouldBe true
        val holle = events.first { it.eventDate == LocalDate.of(2027, 1, 15) }
        holle.ticketUrl shouldBe "https://www.theater-der-kleinen-form.de/ticket.php?id=4719"
    }

    @Test
    fun `keeps the home page as the page of a guest play that links its company's site`() {
        val papiertiger = events.filter { it.title == "Papiertiger" }

        papiertiger.map { it.sourceUrl }.toSet() shouldBe setOf(baseUrl)
        papiertiger.first().sourceId shouldBe "theater_der_kleinen_form:papiertiger-2027-02-06-1100"
        val unlinked = events.single { it.eventDate == LocalDate.of(2027, 2, 28) && it.startTime == LocalTime.of(16, 0) }
        unlinked.title shouldBe "Froschkönig"
        unlinked.sourceUrl shouldBe baseUrl
    }

    @Test
    fun `skips a row without a readable date`() {
        val html =
            """
            <div id="mitte"><h3>demnächst</h3><h5 id='eigene'><a href=x_stueckbeschreibung.htm>Bald</a></h5></div>
            """.trimIndent()

        scraper.scrape(Jsoup.parse(html, baseUrl), baseUrl).shouldBeEmpty()
    }
}
