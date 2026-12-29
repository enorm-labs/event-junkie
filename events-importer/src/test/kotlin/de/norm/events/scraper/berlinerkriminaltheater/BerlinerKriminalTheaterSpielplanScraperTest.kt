package de.norm.events.scraper.berlinerkriminaltheater

import de.norm.events.event.EventType
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.LocalTime

/** Unit tests for [BerlinerKriminalTheaterSpielplanScraper], against the saved `/spielplan/`. */
class BerlinerKriminalTheaterSpielplanScraperTest {
    private val scraper = BerlinerKriminalTheaterSpielplanScraper()
    private val events = scraper.scrape(fixtureDocument("berlinerkriminaltheater/berlinerkriminaltheater-spielplan.html", LISTING), LISTING)

    @Test
    fun `a row gives the date, the start, the format line, the production page, the image and a ticket link`() {
        val matinee = events.first()

        matinee.title shouldBe "Passagier 23"
        matinee.subtitle shouldBe "Psychothriller von Sebastian Fitzek"
        matinee.eventType shouldBe EventType.SHOW.name
        matinee.eventDate shouldBe LocalDate.of(2026, 12, 29)
        matinee.startTime shouldBe LocalTime.of(16, 0)
        matinee.sourceUrl shouldBe "$BASE/events/passagier-23/"
        matinee.sourceId shouldBe "berliner_kriminal_theater:2026-12-29-1600"
        matinee.imageUrl shouldBe "$BASE/wp-content/uploads/2018/06/MG_2618a-2048x1433.jpg"
        matinee.ticketUrl shouldBe "https://kriminaltheater-shop.comfortticket.de/de/veranstaltung/57678a4e-f59a-42ed-965e-a76eca48cb14/6673"
    }

    @Test
    fun `every performance at the house is read, and each has its own sourceId`() {
        events shouldHaveSize 95
        events.map { it.sourceId }.distinct() shouldHaveSize 95
        events.last().eventDate shouldBe LocalDate.of(2027, 6, 5)
    }

    @Test
    fun `a matinee and an evening of one production on one day are two rows on one page`() {
        val day = events.filter { it.eventDate == LocalDate.of(2026, 12, 29) }

        day.map { it.startTime } shouldBe listOf(LocalTime.of(16, 0), LocalTime.of(20, 0))
        day.map { it.sourceUrl }.distinct() shouldHaveSize 1
        day.map { it.ticketUrl }.distinct() shouldHaveSize 2
    }

    @Test
    fun `the New Year's Eve rows keep the venue's billing, listed out of order`() {
        events.filter { it.eventDate == LocalDate.of(2026, 12, 31) }.map { it.title to it.startTime } shouldBe
            listOf("Silvesterveranstaltung - 39 Stufen" to LocalTime.of(19, 0), "Silvesterveranstaltung - 39 Stufen" to LocalTime.of(15, 30))
    }

    @Test
    fun `a true-crime evening by a guest is a reading, with its long title whole`() {
        val talk = events.single { it.eventDate == LocalDate.of(2027, 3, 16) }

        talk.title shouldBe "True Crime Stories - Sie müssen mir glauben!"
        talk.eventType shouldBe EventType.READING.name
    }

    @Test
    fun `the whisky readings on the restaurant ship are at another house and dropped`() {
        events.filter { it.title.startsWith("EISKALT") }.shouldBeEmpty()
    }

    @Test
    fun `a row with an unreadable date is skipped and the rest stay`() {
        val html =
            """
            <div class="stueck-wrapper stueck-liste"><div class="stueck-datum-liste"><div class="woche">Di <span>///</span></div>
            <div class="inner-date">bald</div><div class="uhrzeit">20:00 Uhr</div></div>
            <div class="stueck-titel"><h2><a href="$BASE/events/x/">X</a></h2></div></div>
            <div class="stueck-wrapper stueck-liste"><div class="stueck-datum-liste"><div class="woche">Mi <span>///</span></div>
            <div class="inner-date">30.12.2026</div><div class="uhrzeit">20:00 Uhr</div></div>
            <div class="stueck-titel"><h2><a href="$BASE/events/y/">Y</a></h2></div></div>
            """.trimIndent()

        scraper.scrape(Jsoup.parse(html, LISTING), LISTING).map { it.title } shouldBe listOf("Y")
    }

    private companion object {
        const val BASE = "https://www.kriminaltheater.de"
        const val LISTING = "$BASE/spielplan/"
    }
}
