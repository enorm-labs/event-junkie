package de.norm.events.scraper.freiheitfuenfzehn

import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.LocalTime

/** Unit tests for [FreiheitFuenfzehnOverviewPageScraper], against a copy of the programme saved on 2027-01-01. */
class FreiheitFuenfzehnOverviewPageScraperTest {
    private val baseUrl = "https://freiheit15.com/kulturwelt"
    private val scraper = FreiheitFuenfzehnOverviewPageScraper()

    private val events: List<ScrapedEvent> by lazy {
        scraper.scrape(fixtureDocument("freiheitfuenfzehn/freiheit-fuenfzehn-overview.html", baseUrl), baseUrl)
    }

    private fun night(date: String) = events.single { it.eventDate == LocalDate.parse(date) }

    private fun item(
        title: String,
        month: String = "Sa · Jan 2027",
        day: String = "02",
        path: String = "some-night"
    ) = """
        <ul><li class="event-list__item">
          <div class="event-meta-date__day">$day</div><div class="event-meta-date__month">$month</div>
          <div class="event__info-title"><h3><a href="$baseUrl/$path">$title</a></h3></div>
        </li></ul>
        """.trimIndent()

    private fun scrape(vararg items: String) = scraper.scrape(Jsoup.parse(items.joinToString(""), baseUrl), baseUrl)

    @Test
    fun `scrape reads the programme without the tree burning and the beer pong cup`() {
        events shouldHaveSize 37
        events.map { it.sourceId }.distinct() shouldHaveSize 37
        events.none { it.title.contains("verbrennen") || it.title.contains("Bierpong") } shouldBe true
    }

    @Test
    fun `scrape maps a fully populated night`() {
        val event = night("2027-01-24")

        event.title shouldBe "Wenzel"
        event.subtitle shouldBe "Ich lebe gern"
        event.eventType shouldBe "CONCERT"
        event.doorsTime shouldBe LocalTime.of(17, 0)
        event.startTime shouldBe LocalTime.of(18, 0)
        event.pricePresale shouldBe "28".toBigDecimal()
        event.priceBoxOffice shouldBe "35".toBigDecimal()
        event.priceNote.shouldBeNull()
        event.free shouldBe false
        event.ticketUrl shouldBe "https://freiheit15.ticket.io/3XX7q44C/"
        event.imageUrl shouldBe "https://freiheit15.com/media/pages/kulturwelt/wenzel/5aa3c39340-1768308900/wenzel-trio.webp"
        event.sourceUrl shouldBe "https://freiheit15.com/kulturwelt/wenzel"
        event.sourceId shouldBe "freiheit_fuenfzehn:wenzel"
        event.artists.map { it.name } shouldContainExactly listOf("Wenzel")
    }

    @Test
    fun `a series night is keyed by its dated page`() {
        val event = night("2027-03-18")

        event.sourceId shouldBe "freiheit_fuenfzehn:poetry-slam-2027-03-18-19-00"
        event.eventType shouldBe "READING"
        event.artists.shouldBeEmpty()
        event.ticketUrl.shouldBeNull()
    }

    @Test
    fun `a combination ticket is a note beside the two prices`() {
        val event = night("2027-02-13")

        event.pricePresale shouldBe "12.5".toBigDecimal()
        event.priceBoxOffice shouldBe "17".toBigDecimal()
        event.priceNote shouldBe "Kombi-Ticket: 20 €"
    }

    @Test
    fun `a month the site spells out is read, and a night without prices has none`() {
        night("2027-06-13").title shouldBe "Die Zöllner"
        night("2027-10-01").pricePresale.shouldBeNull()
        scrape(item("Sommerkonzert", month = "Do · Juli 2027", day = "01")).single().eventDate shouldBe LocalDate.of(2027, 7, 1)
    }

    @Test
    fun `each night is typed by its title, then by its kind of page`() {
        night("2027-02-14").eventType shouldBe "SCREENING"
        night("2027-02-25").eventType shouldBe "QUIZ"
        night("2027-01-15").eventType shouldBe "PARTY"
        night("2027-01-30").eventType shouldBe "PARTY"
        events.filter { it.eventType == "CONCERT" }.map { it.title } shouldContainExactly
            listOf("Jailbreakers", "Wenzel", "Polkaholix", "Die Zöllner")
    }

    @Test
    fun `an undated evening of the house bills no act`() {
        val events = scrape(item("Halloween im Biergarten"), item("Sunset Lounge"), item("Bingo"), item("Kinosommer im Liegestuhl"))

        events.map { it.eventType } shouldContainExactly listOf("OTHER", "PARTY", "QUIZ", "SCREENING")
        events.take(2).flatMap { it.artists }.shouldBeEmpty()
    }

    @Test
    fun `a market is dropped, and a night without a date is skipped`() {
        scrape(item("Flohmarkt an der Spree"), item("Ohne Datum", month = "demnächst"), item("Jailbreakers")).map { it.title } shouldContainExactly
            listOf("Jailbreakers")
    }
}
