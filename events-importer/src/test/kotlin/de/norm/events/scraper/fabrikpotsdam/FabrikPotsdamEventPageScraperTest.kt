package de.norm.events.scraper.fabrikpotsdam

import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldStartWith
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDateTime

class FabrikPotsdamEventPageScraperTest {
    private val scraper = FabrikPotsdamEventPageScraper()

    private fun page(
        file: String,
        id: Int
    ) = scraper.scrape(fixtureDocument("fabrikpotsdam/$file", "https://www.fabrikpotsdam.de/event/$id")).shouldNotBeNull()

    @Test
    fun `reads the text, the first photo, the genre, the full prices and the room of each date`() {
        val page = page("fabrikpotsdam-fragments-of-the-future.html", 1894)

        page.description.shouldNotBeNull() shouldStartWith "Fragments of the Future breaks down the present"
        page.imageUrl shouldBe "https://www.fabrikpotsdam.de/files/event/image/web_Fragments_of_the_future_c_Markus_Bertuzzo__92__Kopie.jpeg"
        page.genre shouldBe "Dance / performance"
        page.pricePresale shouldBe BigDecimal("16")
        page.priceBoxOffice shouldBe BigDecimal("17")
        page.free shouldBe false
        page.rooms[LocalDateTime.of(2027, 1, 21, 19, 0)] shouldBe "Waschhaus Arena"
    }

    @Test
    fun `takes the cover when the carousel holds no photo`() {
        val page = page("fabrikpotsdam-event-1899.html", 1899)

        page.imageUrl shouldBe "https://www.fabrikpotsdam.de/static/cover/event/image/web_ACOID_quer___Markus_Bertuzzo_Kopie_2.jpeg"
    }

    @Test
    fun `prefers the carousel photo to the cover`() {
        val page = page("fabrikpotsdam-event-1904.html", 1904)

        page.imageUrl shouldBe
            "https://www.fabrikpotsdam.de/files/event/image/web_Find_no_words_to_say_____Berliner_Festspiele_Dave_Grossmann-16_Kopie.jpeg"
    }

    @Test
    fun `takes the first price after each label, not a double bill's`() {
        val html =
            """<div id="content"><div id="priceinfo"><div class="inner"><p>Advance sale: 13 € / red. 6 €<br>Evening box office: 14 € / red. 6 €<br>
               Double bill: Advance booking: 20 € / red. 9 €<br>Evening box office: 21 €</p></div></div></div>"""
        val page = scraper.scrape(Jsoup.parse(html, "https://www.fabrikpotsdam.de/event/1904")).shouldNotBeNull()

        page.pricePresale shouldBe BigDecimal("13")
        page.priceBoxOffice shouldBe BigDecimal("14")
    }

    @Test
    fun `reads an exhibition's free admission`() {
        val page = page("fabrikpotsdam-in-the-glow.html", 1900)

        page.genre shouldBe "Exhibition"
        page.free shouldBe true
        page.pricePresale.shouldBeNull()
    }
}
