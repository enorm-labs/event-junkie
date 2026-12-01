package de.norm.events.scraper.radialsystem

import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldStartWith
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalTime

class RadialsystemProductionPageScraperTest {
    private val scraper = RadialsystemProductionPageScraper()
    private val base = "https://www.radialsystem.de/de/veranstaltungen/"

    private fun event(
        date: LocalDate,
        start: LocalTime
    ) = ScrapedEvent(title = "t", eventDate = date, startTime = start, sourceUrl = base, sourceId = "radialsystem:t")

    @Test
    fun `prices each date with the lowest full price of its categories`() {
        val production = scraper.scrape(fixtureDocument("radialsystem/radialsystem-zweiland.html", "${base}zweiland-12-2026/"))!!

        production.prices.size shouldBe 5
        val priced = production.applyTo(event(LocalDate.of(2026, 12, 13), LocalTime.of(16, 0)))
        priced.pricePresale shouldBe BigDecimal("16")
        priced.priceNote!! shouldStartWith "42 Euro"
    }

    @Test
    fun `leaves a concession for one group out of the price`() {
        val production = scraper.scrape(fixtureDocument("radialsystem/radialsystem-suspects-in-heels.html", "${base}suspects-in-heels/"))!!

        production.applyTo(event(LocalDate.of(2026, 12, 11), LocalTime.of(22, 0))).pricePresale shouldBe BigDecimal("15")
    }

    @Test
    fun `leaves a date the page does not list unpriced`() {
        val production = scraper.scrape(fixtureDocument("radialsystem/radialsystem-zweiland.html", "${base}zweiland-12-2026/"))!!

        production.applyTo(event(LocalDate.of(2026, 12, 14), LocalTime.of(20, 0))).pricePresale.shouldBeNull()
    }

    @Test
    fun `reads nothing from a page without dates`() {
        scraper.scrape(Jsoup.parse("<html><body></body></html>", base)).shouldBeNull()
    }
}
