package de.norm.events.scraper.bigfeeling

import de.norm.events.event.EventFeature
import de.norm.events.event.EventType
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import java.time.LocalDate
import java.time.LocalTime

/** Unit tests for [BigFeelingListingPageScraper], against the saved list of all three halls. */
class BigFeelingListingPageScraperTest {
    private val document = fixtureDocument("bigfeeling/bigfeeling-veranstaltungen.html", LISTING)

    private fun rows(venue: BigFeelingVenue) = BigFeelingListingPageScraper().scrape(document, LISTING, venue)

    @Test
    fun `each hall keeps its own cards, and the arena drops its sport`() {
        rows(BigFeelingVenue.STADTHALLE) shouldHaveSize 22
        rows(BigFeelingVenue.S_ARENA) shouldHaveSize 12
        rows(BigFeelingVenue.OFENHAUS) shouldHaveSize 1
        rows(BigFeelingVenue.S_ARENA).none { "LOK Bernau" in it.title || "Hussitencup" in it.title || "FightNight" in it.title } shouldBe true
    }

    @Test
    fun `a card gives the Berlin date and clock, the poster and the slug`() {
        val event = rows(BigFeelingVenue.OFENHAUS).single()

        event.title shouldBe "Youn Sun Nah & Trio"
        event.eventDate shouldBe LocalDate.of(2027, 3, 19)
        event.startTime shouldBe LocalTime.of(19, 30)
        event.sourceId shouldBe "ofenhaus_am_gaswerk:youn-sun-nah-trio"
        event.sourceUrl shouldBe "https://www.bigfeeling-events.de/de/event/youn-sun-nah-trio"
        event.eventType shouldBe EventType.CONCERT.name
        event.typeIsFallback shouldBe false
    }

    @Test
    fun `a postponement leaves the title`() {
        rows(BigFeelingVenue.S_ARENA).single { it.sourceId == "s_arena_bernau:heino-verschoben-vom-22112026" }.title shouldBe "Heino"
    }

    @Test
    fun `a night filed for children is marked, and is a show when filed under that alone`() {
        val tabaluga = rows(BigFeelingVenue.S_ARENA).single { it.title == "Tabaluga und Lilli" }

        tabaluga.features.single().feature shouldBe EventFeature.FOR_CHILDREN
        tabaluga.eventType shouldBe EventType.SHOW.name
    }

    @ParameterizedTest(name = "{0} is {1}")
    @CsvSource(
        delimiter = '|',
        value = [
            "SUZI QUATRO|CONCERT",
            "Weihnachtsmarkt mit der Familie OXO 86|CONCERT",
            "Lisa Eckhart - Ich war mal wer|COMEDY",
            "TECHNOARENA Bernau|PARTY",
            "Eiskönigin 1 & 2 - Musik-Show auf Eis|SHOW",
            "Die Schlümpfe - Das Musical|SHOW",
            // A hall's title word beats a Comedy category (events 18057 and 18075).
            "VENGA VENGA Bernau|PARTY"
        ]
    )
    fun `the category or the title types the night`(
        title: String,
        type: EventType
    ) {
        rows(BigFeelingVenue.S_ARENA).single { it.title == title }.eventType shouldBe type.name
    }

    @Test
    fun `the Stadthalle's party nights and revue are typed by their title words, with no date in the title (events 18072, 18075, 18081)`() {
        val rows = rows(BigFeelingVenue.STADTHALLE)

        rows.single { it.title.startsWith("Täuschungsmanöver") }.eventType shouldBe EventType.SHOW.name
        rows.single { it.title == "100% Tanzmusik" }.eventType shouldBe EventType.PARTY.name
        rows.filter { it.title.startsWith("Ü50") }.map { it.title } shouldBe listOf("Ü50 Party", "Ü50 Party")
    }

    private companion object {
        const val LISTING = "https://www.bigfeeling-events.de/de/veranstaltungen"
    }
}
