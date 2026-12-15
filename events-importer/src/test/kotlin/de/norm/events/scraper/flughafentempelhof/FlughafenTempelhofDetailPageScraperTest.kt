package de.norm.events.scraper.flughafentempelhof

import de.norm.events.event.EventType
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldStartWith
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalTime

class FlughafenTempelhofDetailPageScraperTest {
    private val scraper = FlughafenTempelhofDetailPageScraper()

    @Test
    fun `reads a concert page's date, start, promoter, ticket link and prose`() {
        val event = scraper.scrape(fixtureDocument("thf/thf-detail-concert.html", CONCERT_URL), CONCERT_URL).shouldNotBeNull()

        event.title shouldBe "Harry Styles"
        event.subtitle shouldBe "Together, Together - Zusatzshow"
        event.eventType shouldBe EventType.CONCERT.name
        event.eventDate shouldBe LocalDate.of(2027, 7, 9)
        event.startTime shouldBe LocalTime.of(20, 0)
        event.doorsTime.shouldBeNull()
        event.promoters shouldContainExactly listOf("Live Nation GmbH")
        event.ticketUrl shouldBe "https://www.livenation.de/harry-styles-tickets-adp971975"
        event.description.shouldNotBeNull() shouldStartWith "Der internationale Superstar Harry Styles"
        event.sourceId shouldBe "flughafen_tempelhof:harry-styles-in-berlin-together-together-zusatzshow"
    }

    @Test
    fun `reads a talk's room, doors and admission, and leaves the house out of the promoters`() {
        val event = scraper.scrape(fixtureDocument("thf/thf-detail-talk.html", TALK_URL), TALK_URL).shouldNotBeNull()

        event.eventType shouldBe EventType.READING.name
        event.eventDate shouldBe LocalDate.of(2027, 1, 28)
        event.startTime shouldBe LocalTime.of(19, 0)
        event.doorsTime shouldBe LocalTime.of(18, 30)
        event.room shouldBe "THF TOWER"
        event.pricePresale shouldBe BigDecimal("5")
        event.priceNote shouldBe "5 Euro; ermäßigt 3 Euro"
        event.promoters.shouldBeEmpty()
        event.ticketUrl.shouldNotBeNull() shouldStartWith "https://www.universe.com/events/"
    }

    @Test
    fun `a page without a date is null`() {
        val html = """<div class="frame-type-sfeventmgt_pieventdetail"><h1 class="event-detail-title">Ohne Datum</h1></div>"""

        scraper.scrape(Jsoup.parse(html, TALK_URL), TALK_URL).shouldBeNull()
    }

    private companion object {
        const val CONCERT_URL =
            "https://www.thf-berlin.de/aktuelles/veranstaltungen/veranstaltung/harry-styles-in-berlin-together-together-zusatzshow"
        const val TALK_URL =
            "https://www.thf-berlin.de/aktuelles/veranstaltungen/veranstaltung/chaos-resist-ein-abend-mit-antje-schrupp-und-katrin-roenicke"
    }
}
