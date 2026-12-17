package de.norm.events.scraper.kabarettobelisk

import de.norm.events.event.ArtistRole
import de.norm.events.event.EventType
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.LocalTime

class KabarettObeliskOverviewPageScraperTest {
    private val baseUrl = "https://www.reservix.de/potsdam/venue/kabarett-obelisk-potsdam/v16677"
    private val events = listOf("1", "2", "5").flatMap { page(it) }

    private fun page(number: String) =
        KabarettObeliskOverviewPageScraper().scrape(fixtureDocument("kabarettobelisk/kabarettobelisk-venue-$number.html", baseUrl))

    private fun bySourceId(id: String) = events.single { it.sourceId == "kabarett_obelisk:$id" }

    @Test
    fun `reads every card of a page`() {
        page("1") shouldHaveSize 8
        page("2") shouldHaveSize 8
        page("5") shouldHaveSize 8
        events.map { it.sourceId }.toSet() shouldHaveSize 24
    }

    @Test
    fun `parses a card in full`() {
        val event = bySourceId("2610536")
        event.title shouldBe "Wir schenken uns nichts"
        event.subtitle.shouldBeNull()
        event.eventType shouldBe EventType.COMEDY.name
        event.eventDate shouldBe LocalDate.of(2026, 12, 15)
        event.startTime shouldBe LocalTime.of(19, 30)
        event.imageUrl shouldBe "https://cdn.reservix.com/core/img/event/detailEvent_2610537.jpg"
        event.ticketUrl shouldBe event.sourceUrl
        event.artists.map { it.name } shouldBe listOf("Michael Ranz", "Edgar May")
        event.artists.map { it.role }.toSet() shouldBe setOf(ArtistRole.HEADLINER)
    }

    @Test
    fun `takes the performers from the subtitle when the card has one`() {
        val event = bySourceId("2610438")
        event.title shouldBe "Das Dschungelcamp in Sanssouci"
        event.artists.map { it.name } shouldBe listOf("Bella Liere", "Andreas Zieger", "Lutz Andres")
    }

    @Test
    fun `keeps a three-part title whole and bills the last part`() {
        val event = bySourceId("2610507")
        event.title shouldBe "KI sucht WG - sex 1/2 Wochen mietfrei"
        event.artists.map { it.name } shouldBe listOf("Bella Liere", "Andreas Zieger")
    }

    @Test
    fun `drops the quotes around a title`() {
        bySourceId("2575046").title shouldBe "Die Jahrespresseschau"
    }

    @Test
    fun `a title with no hyphen bills nobody`() {
        val event = bySourceId("2608152")
        event.title shouldBe "Die Comedy-Wundertüte am Dienstag"
        event.artists.shouldBeEmpty()
    }

    @Test
    fun `a premiere is the subtitle, not a performer`() {
        val event = bySourceId("2648082")
        event.title shouldBe "Das ist ja wohl das Letzte!"
        event.subtitle shouldBe "Premiere"
        event.artists.map { it.name } shouldBe listOf("Michael Ranz", "Edgar May")
        bySourceId("2648067").subtitle shouldBe "1. Voraufführung"
    }

    @Test
    fun `a format before the performer is no part of the name`() {
        val event = bySourceId("2636181")
        event.subtitle shouldBe "BUCHPREMIERE"
        event.artists.map { it.name } shouldBe listOf("Tatjana Meissner")
    }

    @Test
    fun `a hyphen right after a full stop splits the billing`() {
        val event = page("8").single { it.sourceId == "kabarett_obelisk:2655684" }
        event.title shouldBe "Die Butter steht wirklich im Kühlschrank! - Männer sind anders. Frauen auch."
        event.artists.map { it.name } shouldBe listOf("Marie Rose Klee")
    }

    @Test
    fun `a spaced hyphen keeps its split on the same page`() {
        val event = page("8").single { it.sourceId == "kabarett_obelisk:2655653" }
        event.title shouldBe "Besser Sex Nach Sechs Als Fünf Vor Zwölf"
        event.artists.map { it.name } shouldBe listOf("Bella Liere", "Andreas Zieger")
    }

    @Test
    fun `a card that names a musical is a show (events 18896 and 18897)`() {
        val card =
            """
            <ul class="p-venue__event-list"><li>
            <a data-sync-id="2700001" href="https://www.reservix.de/tickets-zwei-leben-in-potsdam/e2700001">
              <h3>Zwei Leben - Potsdamer Musical Ladies</h3><div class="c-event-item__subtitle"></div>
              <time>Sa., 13. Feb. 2027</time><time>19:30 Uhr</time>
            </a></li></ul>
            """.trimIndent()
        val event = KabarettObeliskOverviewPageScraper().scrape(Jsoup.parse(card, baseUrl)).single()
        event.eventType shouldBe EventType.SHOW.name
        event.artists.map { it.name } shouldBe listOf("Potsdamer Musical Ladies")
    }
}
