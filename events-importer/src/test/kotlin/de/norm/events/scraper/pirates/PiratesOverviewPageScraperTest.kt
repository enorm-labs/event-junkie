package de.norm.events.scraper.pirates

import de.norm.events.common.BERLIN
import de.norm.events.event.ArtistRole
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.collections.shouldNotContainAnyOf
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime

class PiratesOverviewPageScraperTest {
    private val url = "https://piratesberlin.com/pirates-for-you/"
    private val clock = Clock.fixed(Instant.parse("2026-12-30T10:00:00Z"), BERLIN)
    private val scraper = PiratesOverviewPageScraper(clock)
    private val events = scraper.scrape(fixtureDocument("pirates/pirates-overview.html", url), url)
    private val specials = events.filterNot { it.sourceUrl.endsWith("#freitag") || it.sourceUrl.endsWith("#samstag") }

    private fun on(date: String) = events.single { it.eventDate == LocalDate.parse(date) }

    @Test
    fun `reads every special event, a weekend as one event per night`() {
        specials shouldHaveSize 10
        events.map { it.sourceId }.distinct() shouldHaveSize events.size
    }

    @Test
    fun `a weekly night runs every week for eight weeks, except where a special event takes its date`() {
        events.filter { it.sourceUrl.endsWith("#freitag") }.map { it.eventDate.toString() } shouldContainExactly
            listOf("2027-01-01", "2027-02-12", "2027-02-19")
        events.filter { it.sourceUrl.endsWith("#samstag") }.map { it.eventDate.toString() } shouldContainExactly
            listOf("2027-01-02", "2027-01-09", "2027-01-23", "2027-01-30", "2027-02-13", "2027-02-20")
    }

    @Test
    fun `reads a weekly night's fields, keyed by its weekday and date`() {
        val night = on("2027-01-02")
        night.title shouldBe "PIRATES SCHLAGER"
        night.eventType shouldBe "PARTY"
        night.startTime shouldBe LocalTime.of(21, 0)
        night.doorsTime.shouldBeNull()
        night.sourceId shouldBe "pirates:samstag-02012027"
        night.sourceUrl shouldBe "https://piratesberlin.com/pirates-for-you/#samstag"
        night.imageUrl shouldBe "https://piratesberlin.com/wp-content/uploads/2026/04/pirates-berlin-programm-img-700x700-samstag-2026.jpg"
        night.priceBoxOffice shouldBe BigDecimal(15)
        night.free shouldBe false
        night.description.shouldNotBeNull() shouldContain "Schlager, Pop-Schlager, Kultschlager"
        on("2027-01-01").title shouldBe "HEY FRIDAY"
    }

    @Test
    fun `the restaurant offers on Wednesday and Thursday are not nights`() {
        events.map { it.title } shouldNotContainAnyOf listOf("SPRIZZ DAY", "PIZZA MAKES YOU HAPPY")
    }

    @Test
    fun `reads a night's fields, keyed by its anchor`() {
        val night = on("2027-01-15")
        night.title shouldBe "90ER & 2000ER PARTY"
        night.eventType shouldBe "PARTY"
        night.startTime shouldBe LocalTime.of(21, 0)
        night.doorsTime shouldBe LocalTime.of(21, 0)
        night.sourceId shouldBe "pirates:90er2000er-15012027"
        night.sourceUrl shouldBe "https://piratesberlin.com/pirates-for-you/#90er2000er-15012027"
        night.imageUrl shouldBe "https://piratesberlin.com/wp-content/uploads/2026/12/90er-2000er-15012027.jpg"
        night.priceBoxOffice shouldBe BigDecimal(15)
        night.pricePresale.shouldBeNull()
        night.priceNote shouldBe "FREIER EINTRITT BIS 22 UHR FÜR ALLE; Eintritt ab 22 Uhr an der Abendkasse 15 Euro inklusive 1 Getränk"
        night.ticketUrl.shouldBeNull()
        night.artists.shouldBeEmpty()
        night.description.shouldNotBeNull() shouldContain "Zeitreise in die 90er & 2000er"
        night.description.shouldNotBeNull() shouldNotContain "90ER & 2000ER PARTY"
        night.genreText.shouldNotBeNull() shouldContain "Die Besten Hits aus den 90er & 2000er"
    }

    @Test
    fun `an anchor without a date is keyed with the night's date, and a ticket button is the ticket link`() {
        val night = on("2026-12-31")
        night.sourceId shouldBe "pirates:silvester-31122026"
        night.ticketUrl shouldBe "https://piratesberlin.com/silvester"
        night.doorsTime shouldBe LocalTime.of(20, 0)
        night.startTime.shouldBeNull()
    }

    @Test
    fun `a weekend heading is one event per night, each with its own act and start`() {
        val friday = on("2027-02-05")
        val saturday = on("2027-02-06")
        friday.sourceId shouldBe "pirates:fasching-weekend-05022027"
        saturday.sourceId shouldBe "pirates:fasching-weekend-06022027"
        friday.title shouldBe "PIRATES FASCHING WEEKEND"
        friday.artists.map { it.name } shouldContainExactly listOf("Die Party Piraten")
        saturday.artists.map { it.name } shouldContainExactly listOf("Kati Zucker")
        friday.startTime shouldBe LocalTime.of(21, 0)
    }

    @Test
    fun `a LIVE line bills its acts as live sets, de-shouted`() {
        on("2027-01-16").artists.map { it.name } shouldContainExactly listOf("Jenny Wendelberger")
        val night = on("2027-03-07")
        night.artists.map { it.name } shouldContainExactly listOf("Rockstroh", "DJ Van Tell")
        night.artists.map { it.role }.distinct() shouldContainExactly listOf(ArtistRole.LIVE)
    }

    @Test
    fun `a presale price and a ticket shop link are read where the night prints them`() {
        val night = on("2027-03-07")
        night.pricePresale shouldBe BigDecimal(12)
        night.priceBoxOffice shouldBe BigDecimal(15)
        night.ticketUrl shouldBe "https://piratesberlin.ticket.io/VxCwrxhR/"
    }

    @Test
    fun `an event without a date is skipped`() {
        val html =
            """
            <div id="sonderevents"></div>
            <div><span class="fusion-menu-anchor" id="soon"></span><div class="fusion-text"><h4>DEMNÄCHST<br><span>PARTY</span></h4></div></div>
            """.trimIndent()

        scraper.scrape(Jsoup.parse(html, url), url).shouldBeEmpty()
    }

    @Test
    fun `a page without the special events block is empty`() {
        scraper.scrape(Jsoup.parse("<h3>Club Programm</h3>", url), url).shouldBeEmpty()
    }
}
