package de.norm.events.scraper.blokantine

import de.norm.events.scraper.fixtureDocument
import io.kotest.inspectors.forAll
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class BloKantineOverviewPageScraperTest {
    private val listingUrl = "https://www.blo-ateliers.de/veranstaltungen/"

    private fun scraperOn(day: String) = BloKantineOverviewPageScraper(Clock.fixed(Instant.parse("${day}T10:00:00Z"), ZoneId.of("Europe/Berlin")))

    private fun listing(name: String = "blokantine-overview.html") = fixtureDocument("blokantine/$name", listingUrl)

    @Test
    fun `reads title, date, poster and id of a row`() {
        val event = scraperOn("2026-12-19").scrape(listing(), listingUrl).single()

        event.title shouldBe "BLAST CHRISTMAS – w/ The Allers, Joshburger, The Somnambulist"
        event.eventDate shouldBe LocalDate.of(2026, 12, 19)
        event.endDate.shouldBeNull()
        event.sourceUrl shouldBe "https://www.blo-ateliers.de/blast-christmas-2026/"
        event.sourceId shouldBe "blo_kantine:blast-christmas-2026"
        event.imageUrl shouldBe
            "https://www.blo-ateliers.de/wp-content/uploads/916987389_18063481445796138_326103274485604979_n-1-edited.jpg"
    }

    @Test
    fun `keeps a run until its last day`() {
        val run = scraperOn("2026-12-13").scrape(listing(), listingUrl).single { it.endDate != null }

        run.eventDate shouldBe LocalDate.of(2026, 12, 12)
        run.endDate shouldBe LocalDate.of(2026, 12, 13)
    }

    @Test
    fun `drops every past row, so a listing with no upcoming event yields none`() {
        scraperOn("2026-12-31").scrape(listing(), listingUrl).shouldBeEmpty()
    }

    @Test
    fun `reads every row of an archive page`() {
        scraperOn("2026-01-01").scrape(listing("blokantine-overview-archive.html"), listingUrl) shouldHaveSize 29
    }

    @Test
    fun `leaves the venue unconfirmed until the event page has loaded`() {
        scraperOn("2026-01-01").scrape(listing(), listingUrl).forAll { it.venueUnconfirmed shouldBe true }
    }
}
