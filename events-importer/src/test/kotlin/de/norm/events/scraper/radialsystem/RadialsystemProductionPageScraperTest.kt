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
    fun `gives a performance without text of its own the production's text, as event 16876`() {
        val html =
            """<html><body><div x-data="datesTickets"></div>
            <div class="inset bottom-border from-desktop"><p class="small">Programm</p><div class="richtext"><p>20 01 2027, 21 Uhr</p></div></div>
            <div class="inset bottom-border from-desktop"><div class="richtext"><p>Unsere Gegenwart lässt sich nicht auf eine einzige Erzählung bringen.</p></div></div>
            </body></html>"""
        val production = scraper.scrape(Jsoup.parse(html, base))!!

        production.applyTo(event(LocalDate.of(2027, 1, 22), LocalTime.of(20, 0))).description shouldBe
            "Unsere Gegenwart lässt sich nicht auf eine einzige Erzählung bringen."
        production.applyTo(event(LocalDate.of(2027, 1, 22), LocalTime.of(20, 0)).copy(description = "Own text")).description shouldBe "Own text"
    }

    @Test
    fun `reads nothing from a page without dates`() {
        scraper.scrape(Jsoup.parse("<html><body></body></html>", base)).shouldBeNull()
    }
}
