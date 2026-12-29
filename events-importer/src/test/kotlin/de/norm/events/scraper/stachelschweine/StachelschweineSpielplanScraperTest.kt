package de.norm.events.scraper.stachelschweine

import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalTime

class StachelschweineSpielplanScraperTest {
    private val scraper = StachelschweineSpielplanScraper()
    private val url = "https://diestachelschweine.de/spielplan"

    private val events by lazy { scraper.scrape(fixtureDocument("stachelschweine/stachelschweine-spielplan.html", url), url) }

    @Test
    fun `reads every performance of every month panel`() {
        events shouldHaveSize 133
        events.first().eventDate shouldBe LocalDate.of(2026, 12, 29)
        events.last().eventDate shouldBe LocalDate.of(2027, 5, 19)
        events.map { it.sourceId }.distinct() shouldHaveSize 133
    }

    @Test
    fun `reads one performance with its programme page, ticket link and price`() {
        val show = events.first()

        show.title shouldBe "Die letzten Tage von Deutschland"
        show.eventType shouldBe "COMEDY"
        show.startTime shouldBe LocalTime.of(20, 0)
        show.sourceUrl shouldBe "https://diestachelschweine.de/programm-details/die-letzten-tage-von-deutschland"
        show.sourceId shouldBe "stachelschweine:2026-12-29-2000"
        show.ticketUrl shouldBe "https://tickets.diestachelschweine.de/webshop/webticket/shop?kassierer=web&event=149&el=true"
        show.pricePresale shouldBe BigDecimal("32.00")
        show.priceNote shouldBe "ab 32,00 €"
        show.artists.shouldBeEmpty()
    }

    @Test
    fun `keeps three performances on one day apart by their clock`() {
        val newYearsEve = events.filter { it.eventDate == LocalDate.of(2026, 12, 31) }

        newYearsEve.map { it.startTime } shouldContainExactly listOf(LocalTime.of(14, 0), LocalTime.of(16, 30), LocalTime.of(20, 30))
        newYearsEve.map { it.title } shouldContainExactly
            listOf("Frank Lüdecke „Träumt Weiter!“", "Die letzten Tage von Deutschland", "Zu Risiken fragen Sie Ihre Nebenwirkungen")
    }

    @Test
    fun `bills a soloist named before the programme's title, and nobody from a guest show's title`() {
        events.first { it.eventDate == LocalDate.of(2026, 12, 31) }.artists shouldContainExactly listOf(ScrapedArtist(name = "Frank Lüdecke"))
        events.first { it.eventDate == LocalDate.of(2027, 4, 28) }.artists shouldContainExactly listOf(ScrapedArtist(name = "Frank Lüdecke"))
        events.first { it.eventDate == LocalDate.of(2027, 5, 19) }.artists.shouldBeEmpty()
    }

    @Test
    fun `reads a guest show and types a live podcast as a reading`() {
        val podcast = events.first { it.eventDate == LocalDate.of(2027, 3, 1) }
        val guest = events.first { it.eventDate == LocalDate.of(2027, 5, 19) }

        podcast.title shouldBe "Korte & Rink | Live-Podcast"
        podcast.eventType shouldBe "READING"
        guest.title shouldBe "Litti macht Theater - Die Fussball-Retro-Show"
        guest.eventType shouldBe "COMEDY"
        guest.sourceUrl shouldBe "https://diestachelschweine.de/programm-details/litti-macht-theater"
    }

    @Test
    fun `skips a row whose day the month does not have`() {
        val html =
            """
            <div data-month-panel="2027-02"><div class="row eventim-row"><div class="eventim-row__daynum">30</div>
            <div class="eventim-row__title">Ghost</div></div>
            <div class="row eventim-row"><div class="eventim-row__daynum">28</div><span class="eventim-row__time">18:00</span>
            <div class="eventim-row__title">Ich hab´ noch einen Tesla in Berlin</div></div></div>
            """.trimIndent()

        val parsed = scraper.scrape(Jsoup.parse(html, url), url)

        parsed.map { it.title } shouldContainExactly listOf("Ich hab´ noch einen Tesla in Berlin")
        parsed.single().sourceUrl shouldBe url
        parsed.single().ticketUrl shouldBe null
    }
}
