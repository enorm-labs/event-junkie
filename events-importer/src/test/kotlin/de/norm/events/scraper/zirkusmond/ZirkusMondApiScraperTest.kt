package de.norm.events.scraper.zirkusmond

import de.norm.events.event.EventFeature
import de.norm.events.scraper.fixtureText
import de.norm.events.scraper.withBilingualDescriptionSplit
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalTime

class ZirkusMondApiScraperTest {
    private val scraper = ZirkusMondApiScraper()

    @Test
    fun `lists the ids of the shows to come`() {
        scraper.showIds(fixtureText("zirkusmond/zirkusmond-shows.json")) shouldContainExactly
            listOf(370L, 376L, 377L, 378L, 384L, 379L, 382L, 385L, 383L, 381L)
    }

    @Test
    fun `reads one event per date of a show`() {
        val dates = scraper.scrape(fixtureText("zirkusmond/zirkusmond-show-370.json"))

        dates shouldHaveSize 3
        val first = dates.first()
        first.title shouldBe "Christmas on the Moon 2026"
        first.eventType shouldBe "SHOW"
        first.eventDate shouldBe LocalDate.of(2026, 12, 25)
        first.startTime shouldBe LocalTime.of(19, 30)
        first.doorsTime shouldBe LocalTime.of(18, 30)
        first.pricePresale shouldBe BigDecimal("25")
        first.priceNote shouldBe "25–35 €"
        first.soldOut shouldBe false
        first.sourceUrl shouldBe "https://zirkusmond.de/shows/370"
        first.ticketUrl shouldBe "https://zirkusmond.de/shows/370"
        first.sourceId shouldBe "zirkus_mond:593"
        first.imageUrl.shouldNotBeNull() shouldContain "https://zirkusmond.de/media/"
        first.description.shouldNotBeNull() shouldContain "After a busy move to our new home at Rudolfplatz"
        dates.last().startTime shouldBe LocalTime.of(18, 30)
    }

    @Test
    fun `marks a children's matinee`() {
        val matinee = scraper.scrape(fixtureText("zirkusmond/zirkusmond-show-376.json")).single()

        matinee.features.map { it.feature } shouldContainExactly listOf(EventFeature.FOR_CHILDREN)
        scraper
            .scrape(fixtureText("zirkusmond/zirkusmond-show-370.json"))
            .first()
            .features
            .shouldBeEmpty()
    }

    @Test
    fun `drops the citation marks a text generator left in the poster`() {
        val night = scraper.scrape(fixtureText("zirkusmond/zirkusmond-show-378.json")).single()

        night.description.shouldNotBeNull() shouldNotContain "cite:"
        night.description.shouldNotBeNull() shouldNotContain "```"
    }

    @Test
    fun `keeps the German and English labels on lines of their own, so the import can cut the text`() {
        val text =
            scraper
                .scrape(fixtureText("zirkusmond/zirkusmond-show-381.json"))
                .single()
                .description
                .shouldNotBeNull()

        text.lines().map { it.trim() } shouldContainAll listOf("DE", "EN")
    }

    @Test
    fun `puts an inline language label on a line of its own and drops the ornament lines`() {
        val show = scraper.scrape(fixtureText("zirkusmond/zirkusmond-show-385.json")).single()
        val text = show.description.shouldNotBeNull()
        val lines = text.lines().map { it.trim() }

        lines shouldContainAll listOf("EN", "CLOWN SHOW", "DE", "CLOWN-SHOW")
        lines.none { it == "◆" } shouldBe true
        text shouldNotContain "\n\n\n"
        show.withBilingualDescriptionSplit().descriptionAlt.shouldNotBeNull() shouldContain "Wie nutzen wir Smartphones?"
    }

    @Test
    fun `a broken show is no event`() {
        scraper.scrape("{").shouldBeEmpty()
    }

    private infix fun List<String>.shouldContainAll(expected: List<String>) = expected.forEach { (it in this) shouldBe true }
}
