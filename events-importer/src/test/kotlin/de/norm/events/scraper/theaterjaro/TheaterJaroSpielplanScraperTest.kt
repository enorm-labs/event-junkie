package de.norm.events.scraper.theaterjaro

import de.norm.events.event.EventFeature
import de.norm.events.event.EventType
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldStartWith
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.LocalTime

class TheaterJaroSpielplanScraperTest {
    private val baseUrl = "https://www.theater-jaro.de/spielplan/"
    private val scraper = TheaterJaroSpielplanScraper()
    private val events = scraper.scrape(fixtureDocument("theaterjaro/theaterjaro-spielplan.html", baseUrl), baseUrl)

    @Test
    fun `reads every performance of the season with its own id, as a show for children`() {
        events.size shouldBe 86
        events.map { it.sourceId }.toSet().size shouldBe events.size
        events.map { it.eventType }.toSet() shouldBe setOf(EventType.SHOW.name)
        events.all { event -> event.features.any { it.feature == EventFeature.FOR_CHILDREN } } shouldBe true
        events.minOf { it.eventDate } shouldBe LocalDate.of(2026, 12, 24)
        events.maxOf { it.eventDate }.year shouldBe 2027
    }

    @Test
    fun `reads a performance with its date, time, play page, age range and shop`() {
        val show = events.first { it.eventDate == LocalDate.of(2026, 12, 24) }

        show.title shouldBe "Frau Schaum und ein Dinosaurier unterm Weihnachtsbaum"
        show.startTime shouldBe LocalTime.of(11, 30)
        show.sourceUrl shouldBe "https://www.theater-jaro.de/stuecke/frau-schaum-und-ein-dinosaurier-unterm-weihnachtsbaum/"
        show.sourceId shouldBe "theater_jaro:frau-schaum-und-ein-dinosaurier-unterm-weihnachtsbaum-2026-12-24-1130"
        show.ticketUrl shouldBe "https://theater-jaro.firstvoucher.com/tickets"
        show.features.single().phrase shouldBe "Ab 3 – 8 Jahre"
    }

    @Test
    fun `drops the new-play marker from the title, and keeps a morning row without a shop`() {
        val mokito = events.filter { it.sourceUrl.endsWith("/mokito-und-der-papagei/") }

        mokito.map { it.title }.toSet() shouldBe setOf("Mokito und der Papagei")
        events.first { it.eventDate == LocalDate.of(2027, 2, 2) && it.title == "Waschtag bei Familie Clown" }.ticketUrl shouldBe null
    }

    @Test
    fun `takes the year from the month heading`() {
        val january = events.first { it.title == "Mario der Eismann und der Pinguin" }

        january.eventDate shouldBe LocalDate.of(2027, 1, 2)
        january.startTime shouldBe LocalTime.of(16, 0)
    }

    @Test
    fun `keeps a row without an age range, and skips one without a readable date`() {
        val html =
            """
            <h3>Mai 2027</h3><div class='scheduleMonth'>
              <div class='line'><span class='date'>Sa. 01. Mai</span><span class='time'>16:00 Uhr</span>
                <span class='repertoire'><a href='/stuecke/neu/'>Neu</a></span></div>
              <div class='line'><span class='date'>demnächst</span><span class='time'>16:00 Uhr</span>
                <span class='repertoire'><a href='/stuecke/spaeter/'>Später</a></span></div>
            </div>
            <div class='scheduleMonth'><div class='line'><span class='date'>So. 02. Mai</span>
                <span class='repertoire'><a href='/stuecke/ohne-monat/'>Ohne Monat</a></span></div></div>
            """.trimIndent()

        val rows = scraper.scrape(Jsoup.parse(html, baseUrl), baseUrl)

        rows.map { it.title } shouldBe listOf("Neu")
        rows
            .single()
            .features
            .single()
            .phrase shouldStartWith "Für Kinder"
        rows.single().ticketUrl shouldBe null
        scraper.scrape(Jsoup.parse("<html><body></body></html>", baseUrl), baseUrl).shouldBeEmpty()
    }
}
