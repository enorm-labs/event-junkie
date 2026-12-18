package de.norm.events.scraper.planetarium

import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldStartWith
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import java.math.BigDecimal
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
    fun `the Tickets box gives the regular price, and the note keeps the reduced one (event 19919)`() {
        val page = scraper.parse(fixtureDocument("planetarium/planetarium-dark-side-of-the-moon.html", DARK_SIDE)).shouldNotBeNull()

        val event = scraper.apply(page, EVENT, music = false)
        event.pricePresale shouldBe BigDecimal("16.00")
        event.priceNote shouldBe "Regulär 16,00 € / Ermäßigt 12,00 €"
    }

    @Test
    fun `a Live-Konzert in a paragraph that links another production leaves a recorded show a show (event 19768)`() {
        val html =
            """
            <article class="event-page full"><div class="field--name-field-body-wo-summary">
            <p>Mit seiner Musik prägte Peter Schilling ganze Generationen.</p>
            <p><strong>Erleben Sie dieses Musikerlebnis mit Live-Konzert von Peter Schilling und Band: </strong><a href="https://www.planetarium.berlin/veranstaltungen/major-tom-voellig-losgeloest-live">planetarium.berlin/major-tom-live</a></p>
            </div></article>
            """.trimIndent()
        val page = scraper.parse(Jsoup.parse(html, MAJOR_TOM)).shouldNotBeNull()

        page.live shouldBe false
        val event = scraper.apply(page, EVENT.copy(title = "Major Tom: völlig losgelöst"), music = true)
        event.eventType shouldBe "SHOW"
        event.artists shouldBe emptyList()
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(
        delimiter = '|',
        value = [
            "Live Radiant: Lie Ning | Lie Ning",
            "Live Radiant: EMIKA – Fountain Immersive | EMIKA",
            "Kai Schumacher – Metamorphoses | Kai Schumacher",
            "musical spheres: elimako, Bruno Kawelke & Apollo Online | elimako;Bruno Kawelke;Apollo Online",
            "25 Jahre »Le Voyage Abstrait« | ''",
            "Major Tom: völlig losgelöst | ''"
        ]
    )
    fun `a concert bills the act its title names (events 19920, 19786, 19761, 19660, 19907)`(
        title: String,
        acts: String
    ) {
        val page = PlanetariumEventPage(description = null, imageUrl = null, live = true)

        scraper.apply(page, EVENT.copy(title = title), music = true).artists.map { it.name } shouldBe acts.split(";").filter { it.isNotEmpty() }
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
        const val MAJOR_TOM = "https://www.planetarium.berlin/veranstaltungen/major-tom-voellig-losgeloest"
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
