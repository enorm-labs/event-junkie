package de.norm.events.scraper.tdberlin

import de.norm.events.event.EventType
import de.norm.events.scraper.fixtureText
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.LocalTime

class TdBerlinCalendarScraperTest {
    private val events = TdBerlinCalendarScraper().scrape(fixtureText("tdberlin/tdberlin-spielplan.ics"))

    @Test
    fun `reads every performance in the feed`() {
        events shouldHaveSize 18
    }

    @Test
    fun `reads a performance on Berlin time, keyed by its record`() {
        val first = events.first()
        first.title shouldBe "PARAD.ICE"
        first.subtitle shouldBe "eine Klima-Fiktion von Post Theater"
        first.eventType shouldBe EventType.SHOW.name
        first.eventDate shouldBe LocalDate.of(2027, 1, 7)
        first.startTime shouldBe LocalTime.of(18, 0)
        first.sourceUrl shouldBe "https://td.berlin/stuecke/parad-ice"
        first.sourceId shouldBe "td_berlin:3186"
    }

    @Test
    fun `unfolds a long title and a long page URL`() {
        val long = events.first { it.sourceUrl.contains("wer-nicht") }
        long.sourceUrl shouldBe "https://td.berlin/stuecke/wer-nicht-gegen-sich-selbst-denkt-denkt-ueberhaupt-nicht-abwesenheitserfahrungen"
        long.title.startsWith("WER NICHT GEGEN SICH SELBST DENKT, DENKT ÜBERHAUPT NICHT.") shouldBe true
    }
}
