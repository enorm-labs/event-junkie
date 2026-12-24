package de.norm.events.scraper.wintergarten

import de.norm.events.event.EventType
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.time.LocalDate

class WintergartenShowPageScraperTest {
    private val scraper = WintergartenShowPageScraper()

    private fun show(fixture: String): WintergartenShow =
        scraper.scrape(fixtureDocument("wintergarten/$fixture", "https://wintergarten-berlin.de/shows-und-tickets/show/"))

    private val performance =
        ScrapedEvent(
            title = "Rock’n’Roll Celebration",
            eventType = EventType.SHOW.name,
            eventDate = LocalDate.of(2027, 9, 20),
            sourceUrl = "https://wintergarten-berlin.de/shows-und-tickets/rocknroll-celebration/",
            sourceId = "wintergarten:rocknroll-celebration-2027-09-20-2000"
        )

    @Test
    fun `reads a guest show whose text names a concert as a concert`() {
        show("wintergarten-rocknroll-celebration.html").concert shouldBe true
    }

    @Test
    fun `keeps a guest show that is no concert a show`() {
        show("wintergarten-firebirds-burlesque.html").concert shouldBe false
    }

    @Test
    fun `keeps a house variety show a show`() {
        show("wintergarten-disco.html").concert shouldBe false
    }

    @Test
    fun `types a single guest concert CONCERT`() {
        show("wintergarten-rocknroll-celebration.html").applyTo(performance).eventType shouldBe EventType.CONCERT.name
    }

    @Test
    fun `keeps a run of a guest concert a SHOW`() {
        val run = performance.copy(endDate = LocalDate.of(2027, 10, 20))

        WintergartenShow(null, null, null, concert = true).applyTo(run).eventType shouldBe EventType.SHOW.name
    }
}
