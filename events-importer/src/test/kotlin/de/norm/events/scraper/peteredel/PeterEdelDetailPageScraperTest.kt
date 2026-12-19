package de.norm.events.scraper.peteredel

import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldStartWith
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.LocalTime

/** Unit tests for [PeterEdelDetailPageScraper], on four event pages of 2026-12-15. */
class PeterEdelDetailPageScraperTest {
    private val scraper = PeterEdelDetailPageScraper()

    private fun scrape(
        fixture: String,
        slug: String
    ) = scraper.scrape(fixtureDocument("peteredel/$fixture", "https://www.peteredel.de/events/$slug/"), "https://www.peteredel.de/events/$slug/")

    @Test
    fun `reads doors, start, the ticket shop and the description`() {
        val event = scrape("peteredel-detail-flower-face.html", "flower-face-00004").shouldNotBeNull()
        event.title shouldBe "Flower Face"
        event.eventDate shouldBe LocalDate.of(2027, 4, 13)
        event.doorsTime shouldBe LocalTime.of(19, 0)
        event.startTime shouldBe LocalTime.of(20, 0)
        event.ticketUrl shouldBe "https://loft.de/event/20270413-flower-face/"
        event.description.shouldNotBeNull() shouldStartWith "Wie viel Schmerz braucht es"
        event.sourceId shouldBe "peter_edel:flower-face-00004"
    }

    @Test
    fun `reads the house's own ticket shop`() {
        val event = scrape("peteredel-detail-after-work.html", "after-work-videodome-00011").shouldNotBeNull()
        event.ticketUrl shouldBe "https://www.eventim-light.com/de/a/60d4251b9700c742d183bbe5/e/6a3d1cbac56e7adfb0e1f2ea"
        event.doorsTime shouldBe LocalTime.of(18, 0)
        event.startTime shouldBe LocalTime.of(18, 0)
    }

    @Test
    fun `keeps the ticket link of a sold-out night`() {
        val event = scrape("peteredel-detail-sold-out.html", "das-grosse-advents-rudelsingen-00001").shouldNotBeNull()
        event.ticketUrl shouldBe "https://tickets.rudelsingen.de/event/das-advents-rudelsingen-2026-in-weiensee-h5vubs"
        event.doorsTime shouldBe LocalTime.of(15, 0)
        event.startTime shouldBe LocalTime.of(16, 0)
    }

    @Test
    fun `reads a children's concert sold through its organiser`() {
        val event = scrape("peteredel-detail-kinderphilharmonie.html", "kinderphilharmonie-klassik-fuer-kleine-1-3-jahre-104796").shouldNotBeNull()
        event.eventDate shouldBe LocalDate.of(2026, 12, 30)
        event.doorsTime shouldBe LocalTime.of(14, 45)
        event.startTime shouldBe LocalTime.of(15, 0)
        event.ticketUrl.shouldNotBeNull() shouldStartWith "https://stagedates.com/events/mit-glitzerswing-ins-neue-jahr"
    }

    @Test
    fun `reads a collapsed doors and start label as one time`() {
        val document =
            Jsoup.parse(
                """<section class="event-detail"><p class="event-detail__date"><time datetime="2027-01-03">Sonntag</time></p>
                   |<h1 class="event-detail__title">Tanztee</h1>
                   |<div class="event-detail__info-cell--admission"><dl><dt>Beginn &amp; Einlass:</dt><dd>15:00 Uhr</dd></dl></div></section>
                """.trimMargin(),
                "https://www.peteredel.de/events/tanztee-1/"
            )
        val event = scraper.scrape(document, "https://www.peteredel.de/events/tanztee-1/").shouldNotBeNull()
        event.doorsTime shouldBe LocalTime.of(15, 0)
        event.startTime shouldBe LocalTime.of(15, 0)
        event.ticketUrl.shouldBeNull()
        event.description.shouldBeNull()
    }

    @Test
    fun `returns null for a page that is no event page`() {
        scraper.scrape(Jsoup.parse("<html><body><main></main></body></html>"), "https://www.peteredel.de/events/x-1/").shouldBeNull()
    }
}
