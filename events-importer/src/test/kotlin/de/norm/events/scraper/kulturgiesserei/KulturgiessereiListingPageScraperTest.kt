package de.norm.events.scraper.kulturgiesserei

import de.norm.events.event.EventFeature
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import java.time.LocalDate
import java.time.LocalTime

/** Unit tests for [KulturgiessereiListingPageScraper], against the saved listing of 31 rows from December 2026 to March 2027. */
class KulturgiessereiListingPageScraperTest {
    private val events =
        KulturgiessereiListingPageScraper().scrape(fixtureDocument("kulturgiesserei/kulturgiesserei-veranstaltungen.html", LISTING), LISTING)

    @Test
    fun `a row gives the full title, the date, the start, the image and the id`() {
        val engerling = events.single { it.title == "Engerling 50+1 Tour Abschlusskonzert" }

        engerling.eventDate shouldBe LocalDate.of(2026, 12, 19)
        engerling.startTime shouldBe LocalTime.of(20, 0)
        engerling.eventType shouldBe "CONCERT"
        engerling.sourceId shouldBe "kulturgiesserei:2221"
        engerling.sourceUrl shouldBe "https://kulturgiesserei.de/veranstaltung/Engerling_501_Tour_Abschlusskonzert/2221"
        engerling.imageUrl shouldBe "https://kulturgiesserei.de/img/source/veranstaltungen/2025/50_Jahre_Engerling.jpg"
        engerling.soldOut shouldBe false
    }

    @Test
    fun `the month heading gives the year, so a January row is in the next year`() {
        events.single { it.sourceId == "kulturgiesserei:2234" }.eventDate shouldBe LocalDate.of(2027, 1, 9)
        events.single { it.sourceId == "kulturgiesserei:2255" }.eventDate shouldBe LocalDate.of(2027, 3, 14)
    }

    @Test
    fun `the Treffen and Aktion rows are dropped`() {
        events shouldHaveSize 19
        listOf("Café INTERNATIONAL", "Blutspende", "Musikwerkstatt", "FLINTA", "Barsession").forEach { word ->
            events.none { word in it.title } shouldBe true
        }
    }

    @Test
    fun `the badge marks a performance sold out`() {
        events.single { it.sourceId == "kulturgiesserei:2204" }.soldOut shouldBe true
        events.single { it.sourceId == "kulturgiesserei:2243" }.soldOut shouldBe false
    }

    @Test
    fun `a row filed under Für Kinder is for children`() {
        val kino = events.single { it.sourceId == "kulturgiesserei:2189" }

        kino.features.map { it.feature } shouldBe listOf(EventFeature.FOR_CHILDREN)
        events.single { it.sourceId == "kulturgiesserei:2221" }.features shouldBe emptyList()
    }

    @ParameterizedTest(name = "{0} is {1}")
    @CsvSource(
        delimiter = '|',
        value = [
            "kulturgiesserei:2221|CONCERT",
            "kulturgiesserei:2235|CONCERT",
            "kulturgiesserei:2232|COMEDY",
            "kulturgiesserei:2204|SHOW",
            "kulturgiesserei:2189|SCREENING",
            "kulturgiesserei:2236|SCREENING",
            "kulturgiesserei:2238|CONCERT"
        ]
    )
    fun `the category types the night, and the title a children's afternoon`(
        sourceId: String,
        type: String
    ) {
        events.single { it.sourceId == sourceId }.eventType shouldBe type
    }

    private companion object {
        const val LISTING = "https://kulturgiesserei.de/veranstaltungen"
    }
}
