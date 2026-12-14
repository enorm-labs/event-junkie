package de.norm.events.scraper.twerk

import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldStartWith
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalTime
import java.time.MonthDay

class TWerkProductionPageScraperTest {
    private val scraper = TWerkProductionPageScraper()

    private fun page(slug: String) = scraper.scrape(fixtureDocument("twerk/twerk-$slug.html", "https://www.t-werk.de/produktion/$slug")).shouldNotBeNull()

    @Test
    fun `reads the text, the picture, the genre and the adult price with the box office surcharge`() {
        val page = page("murmels-reise")

        page.description.shouldNotBeNull() shouldStartWith "Murmel sollte eigentlich längst Winterschlaf halten"
        page.imageUrl shouldBe "https://www.t-werk.de/images/production/t-werk/murmels-reise/murmels-reise.jpg"
        page.genre shouldBe "Erzähltheater mit Figuren und Objekten (4+)"
        page.pricePresale shouldBe BigDecimal("9")
        page.priceBoxOffice shouldBe BigDecimal("10")
    }

    @Test
    fun `reads the house of each date, a tour date in another town included`() {
        val houses = page("murmels-reise").houses

        houses[MonthDay.of(1, 30) to LocalTime.of(16, 0)] shouldBe "T-Werk"
        houses[MonthDay.of(2, 13) to LocalTime.of(10, 0)] shouldBe "Theater des Lachens"
    }

    @Test
    fun `places WOW in the Waschhaus Arena, without a price`() {
        val page = page("wow")

        page.houses[MonthDay.of(1, 8) to LocalTime.of(19, 30)] shouldBe "Waschhaus Arena"
        page.pricePresale.shouldBeNull()
    }

    @Test
    fun `reads a price without the adult label, and the evening surcharge`() {
        val html =
            """<div id="content_main"><h3 class="hl">Zirkus</h3></div>
               <div class="small"><strong>Eintritt:</strong> 21 Euro / ermäßigt 14 Euro (Abendkasse +2 Euro)</div>"""
        val page = scraper.scrape(Jsoup.parse(html, "https://www.t-werk.de/gast-produktion/perfect-timing")).shouldNotBeNull()

        page.pricePresale shouldBe BigDecimal("21")
        page.priceBoxOffice shouldBe BigDecimal("23")
    }
}
