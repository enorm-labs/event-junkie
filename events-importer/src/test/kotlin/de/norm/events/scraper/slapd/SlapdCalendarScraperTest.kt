package de.norm.events.scraper.slapd

import de.norm.events.event.EventType
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalTime

class SlapdCalendarScraperTest {
    private val pageUrl = "https://slapd.de/"
    private val events = SlapdCalendarScraper().scrape(fixtureDocument("slapd/slapd-calendar.html", pageUrl), pageUrl)

    private fun on(
        day: Int,
        title: String
    ) = events.single { it.eventDate == LocalDate.of(2026, 12, day) && it.title == title }

    @Test
    fun `reads every event of the month and skips the closed days, the private hire and the run club`() {
        events shouldHaveSize 15
        events.map { it.title }.toSet().let { titles ->
            titles shouldNotContain "Closed for the holidays"
            titles shouldNotContain "Private celebration"
            titles shouldNotContain "Run Club + Fit to the Beat"
        }
    }

    @Test
    fun `a night with a from price reads the date, the time, the text and the price`() {
        val night = on(5, "KizKonpa Night")

        night.startTime shouldBe LocalTime.of(19, 0)
        night.description shouldBe "The final party of 2026. Konpa class with Nana & Alicia, then DJ Bobby Mix."
        night.eventType shouldBe EventType.PARTY.name
        night.pricePresale shouldBe BigDecimal("10")
        night.priceNote.shouldBeNull()
        night.sourceUrl shouldBe pageUrl
        night.sourceId shouldBe "slapd:2026-12-05-kizkonpa-night"
    }

    @Test
    fun `doors and show times, a range and a dash to late`() {
        on(17, "Unpopular Opinion").let {
            it.doorsTime shouldBe LocalTime.of(18, 30)
            it.startTime shouldBe LocalTime.of(19, 30)
            it.priceNote shouldBe "Donation based"
        }
        on(12, "Rumba Abierta").let {
            it.startTime shouldBe LocalTime.of(18, 0)
            it.endTime shouldBe LocalTime.of(20, 0)
            it.eventType shouldBe EventType.CONCERT.name
        }
        on(31, "Afro-Salsa: New Year's Eve").let {
            it.startTime shouldBe LocalTime.of(20, 0)
            it.endTime.shouldBeNull()
            it.priceNote shouldBe "Tickets at the door"
        }
        on(17, "Home Before Dark").startTime.shouldBeNull()
    }

    @Test
    fun `a presale and a door price, free entry, and a series note that is no price`() {
        on(19, "The Link Up").let {
            it.pricePresale shouldBe BigDecimal("8")
            it.priceBoxOffice shouldBe BigDecimal("20")
        }
        on(3, "Home Before Dark").free shouldBe true
        on(2, "Panda Nation").let {
            it.free shouldBe false
            it.priceNote.shouldBeNull()
            it.eventType shouldBe EventType.PARTY.name
        }
        on(12, "Jera Night").let {
            it.pricePresale shouldBe BigDecimal("3")
            it.priceNote shouldBe "€3 with registration"
        }
    }

    @Test
    fun `the weekday a day prints must match the heading's month`() {
        val html =
            """<div class="cal"><h2>December <span>2026</span></h2><ol class="cal-grid">
              <li class="cal-d"><b>2<i>Thu</i></b><div class="cal-ev"><time>21:00</time><strong>Wrong Day</strong></div></li>
              <li class="cal-d"><b>3<i>Thu</i></b><div class="cal-ev"><time>21:00</time><strong>Right Day</strong></div></li>
            </ol></div>"""

        SlapdCalendarScraper().scrape(Jsoup.parse(html, pageUrl), pageUrl).map { it.title } shouldContainExactly listOf("Right Day")
    }

    @Test
    fun `a page without the calendar or its month reads nothing`() {
        SlapdCalendarScraper().scrape(Jsoup.parse("<html><body></body></html>", pageUrl), pageUrl).shouldBeEmpty()
        SlapdCalendarScraper().scrape(Jsoup.parse("""<div class="cal"><h2>Soon</h2></div>""", pageUrl), pageUrl).shouldBeEmpty()
    }
}
