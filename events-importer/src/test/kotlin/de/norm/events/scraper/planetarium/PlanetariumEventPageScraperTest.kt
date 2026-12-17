package de.norm.events.scraper.planetarium

import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldStartWith
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.time.LocalDate

/** Unit tests for [PlanetariumEventPageScraper] against saved production pages. */
class PlanetariumEventPageScraperTest {
    private val scraper = PlanetariumEventPageScraper()

    @Test
    fun `a page labelled Live types a music row a concert, and the label is no part of the text`() {
        val page = scraper.parse(fixtureDocument("planetarium/planetarium-kai-schumacher-metamorphoses.html", KAI)).shouldNotBeNull()

        page.live shouldBe true
        page.description.orEmpty() shouldStartWith "Der Pianist und Komponist Kai Schumacher"
        page.imageUrl shouldBe "https://www.planetarium.berlin/sites/default/files/styles/xs_hero_swoosh/public/2026-08/_DSF3128.jpg?itok=6MYvbPQA"
        scraper.apply(page, EVENT, music = true).eventType shouldBe "CONCERT"
        scraper.apply(page, EVENT, music = false).eventType shouldBe "SHOW"
    }

    @Test
    fun `a dome show to a recording stays a show`() {
        val page = scraper.parse(fixtureDocument("planetarium/planetarium-dark-side-of-the-moon.html", DARK_SIDE)).shouldNotBeNull()

        page.live shouldBe false
        page.description.orEmpty() shouldStartWith "Das legendäre Konzeptalbum »The Dark Side of the Moon«"
        page.imageUrl.orEmpty() shouldStartWith "https://www.planetarium.berlin/sites/default/files/styles/fullscreen_1920xauto/"
        scraper.apply(page, EVENT, music = true).eventType shouldBe "SHOW"
    }

    @Test
    fun `the English page gives the second language, and a page without a body gives nothing`() {
        val english = fixtureDocument("planetarium/planetarium-dark-side-of-the-moon-en.html", "https://www.planetarium.berlin/en/events/x")

        scraper.description(english).orEmpty() shouldStartWith "The legendary concept album"
        scraper.parse(Jsoup.parse("<main></main>", DARK_SIDE)).shouldBeNull()
    }

    private companion object {
        const val KAI = "https://www.planetarium.berlin/veranstaltungen/kai-schumacher-metamorphoses"
        const val DARK_SIDE = "https://www.planetarium.berlin/veranstaltungen/pink-floyd-dark-side-moon-50years"
        val EVENT =
            ScrapedEvent(
                title = "Show",
                eventType = "SHOW",
                eventDate = LocalDate.of(2027, 2, 23),
                sourceUrl = KAI,
                sourceId = "zeiss_grossplanetarium:1"
            )
    }
}
