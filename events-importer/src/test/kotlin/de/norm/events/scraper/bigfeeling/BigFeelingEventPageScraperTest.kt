package de.norm.events.scraper.bigfeeling

import de.norm.events.event.EventType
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
import java.time.LocalTime

/** Unit tests for [BigFeelingEventPageScraper] and [bigFeelingBilling], against saved event pages. */
class BigFeelingEventPageScraperTest {
    private val scraper = BigFeelingEventPageScraper()

    private fun row(
        title: String,
        url: String,
        type: EventType = EventType.CONCERT
    ) = ScrapedEvent(
        title = title,
        eventType = type.name,
        eventDate = LocalDate.of(2026, 12, 23),
        sourceUrl = url,
        sourceId = "s_arena_bernau:x"
    )

    private fun read(
        name: String,
        title: String,
        url: String,
        type: EventType = EventType.CONCERT
    ) = scraper.enrich(row(title, url, type), fixtureDocument("bigfeeling/bigfeeling-$name.html", url)).shouldNotBeNull()

    @Test
    fun `an arena concert takes the doors, subtitle, text, outside shop and the act after mit`() {
        val event = read("oxo-86", "Weihnachtsmarkt mit der Familie OXO 86", "https://arena-bernau.de/de/event/weihnachtsmarkt-mit-der-familie-oxo-86")

        event.doorsTime shouldBe LocalTime.of(18, 30)
        event.subtitle shouldBe "30 Jahre OXO 86"
        event.description.shouldNotBeNull() shouldStartWith "Oha!"
        event.ticketUrl.shouldNotBeNull() shouldStartWith "https://www.bernaupunkrockleague.de/"
        event.pricePresale.shouldBeNull()
        event.artists.map { it.name } shouldBe listOf("OXO 86")
    }

    @Test
    fun `a Stadthalle show sells its own tickets and prints a from price`() {
        val url = "https://www.stadthalle-am-steintor.de/de/event/variete-show-ein-lebenszeichnen"
        val event = read("variete-show", "Varieté Show - \"Ein Lebenszeichnen\"", url, EventType.SHOW)

        event.pricePresale shouldBe BigDecimal("100.00")
        event.priceNote shouldBe "ab 100,00 €"
        event.ticketUrl shouldBe url
        event.doorsTime shouldBe LocalTime.of(18, 0)
    }

    @Test
    fun `an Ofenhaus concert bills the singer, not her trio`() {
        val event = read("youn-sun-nah", "Youn Sun Nah & Trio", "https://www.bigfeeling-events.de/de/event/youn-sun-nah-trio")

        event.artists.map { it.name } shouldBe listOf("Youn Sun Nah")
        event.subtitle shouldBe "The Voice of Modern Jazz"
    }

    @Test
    fun `a page without an event is null`() {
        scraper.enrich(row("x", "https://arena-bernau.de/de/event/x"), Jsoup.parse("<main></main>")).shouldBeNull()
    }

    @ParameterizedTest(name = "{0} bills {1}")
    @CsvSource(
        delimiter = '|',
        value = [
            "Schlagernacht Bernau mit Marianne Rosenberg, Claudia Jung, Marie Reim u.w.|Marianne Rosenberg, Claudia Jung, Marie Reim",
            "Bernau FEIERT w/. DIE ATZEN, MARCAPASOS, VORTEX|DIE ATZEN, MARCAPASOS, VORTEX",
            "Weihnachtsmarkt mit der Familie OXO 86|OXO 86",
            "Tina Tandler & Band|Tina Tandler",
            "SUZI QUATRO|SUZI QUATRO"
        ]
    )
    fun `the billing names the lineup`(
        title: String,
        billing: String
    ) {
        bigFeelingBilling(title) shouldBe billing
    }

    @ParameterizedTest(name = "{0} bills an orchestra: {1}")
    @CsvSource(
        delimiter = '|',
        value = [
            "Das Brandenburgische Konzertorchester Eberswalde gastiert mit Strauß.|true",
            "Die Berliner Philharmoniker spielen.|true",
            "Musik von Hans Zimmer, gespielt von Orchester und Chor.|false"
        ]
    )
    fun `a classical orchestra is named, and a bare Orchester is not`(
        description: String,
        orchestra: Boolean
    ) {
        billsAnOrchestra(description) shouldBe orchestra
    }

    @Test
    fun `a postponement is cut from the title`() {
        withoutPostponement("Heino - VERSCHOBEN VOM 22.11.2026") shouldBe "Heino"
    }
}
