package de.norm.events.scraper.theaterschiffpotsdam

import de.norm.events.common.BERLIN
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime

/** Unit tests for [TheaterschiffPotsdamSpielplanScraper], against both saved pages of the list. */
class TheaterschiffPotsdamSpielplanScraperTest {
    private val scraper = TheaterschiffPotsdamSpielplanScraper(Clock.fixed(Instant.parse("2026-12-16T10:00:00Z"), BERLIN))
    private val first = scraper.scrape(fixtureDocument("theaterschiffpotsdam/theaterschiffpotsdam-spielplan.html", LISTING), LISTING)
    private val second = scraper.scrape(fixtureDocument("theaterschiffpotsdam/theaterschiffpotsdam-spielplan-2.html", PAGE_2), PAGE_2)

    @Test
    fun `a card gives the date with its year, the start, the run's page and a sourceId per showing`() {
        val arnold = first.single { it.title == "Gefühle nach’m Kalender" }

        arnold.eventDate shouldBe LocalDate.of(2026, 12, 19)
        arnold.startTime shouldBe LocalTime.of(19, 30)
        arnold.subtitle shouldBe "Weihnachtsgeschichten von hier und anderswo"
        arnold.sourceUrl shouldBe "https://www.theaterschiff-potsdam.de/repertoire-2/thomas-arnold-gefuehle-nach-dem-kalender/"
        arnold.sourceId shouldBe "theaterschiff_potsdam:thomas-arnold-gefuehle-nach-dem-kalender-2026-12-19-1930"
        arnold.ticketUrl shouldBe
            "https://www.reservix.de/tickets-thomas-arnold-gefuehle-nach-dem-kalender-weihnachtskultperformance-mit-texten-von-kurt-tucholsky-in-potsdam-theaterschiff-potsdam-am-19-12-2026/e2621788"
        arnold.imageUrl shouldBe "https://www.theaterschiff-potsdam.de/wp-content/uploads/2024/08/Thomas-Arnold_Kalendercolaf-kroehnke-1x1_.jpg"
    }

    @Test
    fun `the night at the French church is dropped, and January rolls into the next year`() {
        first shouldHaveSize 9
        first.none { it.title.startsWith("Jazz-Zaubernacht") } shouldBe true
        second shouldHaveSize 10
        second.first().eventDate shouldBe LocalDate.of(2027, 1, 24)
    }

    @Test
    fun `two showings on one day keep two sourceIds`() {
        first
            .filter { it.title == "Silvesterknaller" }
            .map { it.sourceId } shouldBe
            listOf("theaterschiff_potsdam:silvesterknaller-2026-2026-12-31-1730", "theaterschiff_potsdam:silvesterknaller-2026-2026-12-31-2000")
    }

    @ParameterizedTest(name = "{0} is {1}")
    @CsvSource(
        delimiter = '|',
        value = [
            "Gefühle nach’m Kalender|READING",
            "Silvesterknaller|SHOW",
            "Herzlich Willkommen Zutritt verboten|SHOW",
            "Vergiss nie, dass ich dich liebe!|SHOW",
            "Skizze eines Sommers|READING"
        ]
    )
    fun `the format line, then the house's words, type the night`(
        title: String,
        type: String
    ) {
        (first + second).first { it.title == title }.eventType shouldBe type
    }

    private companion object {
        const val LISTING = "https://www.theaterschiff-potsdam.de/spielplan-tickets/"
        const val PAGE_2 = "https://www.theaterschiff-potsdam.de/spielplan-tickets/page/2/"
    }
}
