package de.norm.events.scraper.apostelpaulus

import de.norm.events.event.EventStatus
import de.norm.events.event.EventType
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalTime

class ApostelPaulusKircheWidgetScraperTest {
    private val scraper = ApostelPaulusKircheWidgetScraper()
    private val page1 = "https://widget.churchdesk.com/de/w/2659/event/465RgMSbRi5g/1/-"
    private val page3 = "https://widget.churchdesk.com/de/w/2659/event/465RgMSbRi5g/3/-"

    private fun events(
        page: Int,
        url: String
    ) = scraper.scrape(fixtureDocument("apostelpaulus/apostelpaulus-page$page.html", url), url)

    @Test
    fun `reads a gospel night with its performers, Berlin time and price`() {
        val event = events(1, page1).first { it.sourceId == "apostel_paulus_kirche:57053495" }

        event.title shouldBe "HARLEM GOSPEL NIGHT"
        event.eventType shouldBe EventType.CONCERT.name
        event.eventDate shouldBe LocalDate.of(2026, 12, 18)
        event.startTime shouldBe LocalTime.of(20, 0)
        event.endTime.shouldBeNull()
        event.sourceUrl shouldBe "https://www.ev-apg.de/b/harlem-gospel-night-57053495"
        event.genre shouldBe "Gospel"
        event.pricePresale shouldBe BigDecimal("28")
        event.priceNote shouldBe "€ 28,-"
        event.free shouldBe false
        event.status shouldBe EventStatus.SCHEDULED.name
        event.imageUrl shouldBe
            "https://edge.churchdesk.com/event-57053495/span7_16-9/public/o/2659/apk_harlem-gospelchor-3.jpg?c=7e52382ee5"
        event.artists.map { it.name } shouldContainExactly listOf("Donna Brown & the GOLDEN GOSPEL PEARLS")
    }

    @Test
    fun `drops the services and the classical nights`() {
        val titles = events(1, page1).map { it.title }

        titles.size shouldBe 16
        titles shouldNotContain "Marktmusik mit Segen | Klavier"
        titles shouldNotContain "Musikalische Christmette im Kerzenschein"
        titles.filter { "Gottesdienst" in it || "Corelli" in it }.shouldBeEmpty()
    }

    @Test
    fun `bills no act for a Candlelight programme`() {
        val candlelight = events(1, page1).filter { it.title.startsWith("CANDLELIGHT") }

        candlelight.size shouldBe 6
        candlelight.forEach { it.artists.shouldBeEmpty() }
    }

    @Test
    fun `reads the acts out of a contributor line`() {
        val events = events(3, page3).associateBy { it.title }

        events.getValue("My Moony Mood: Jazz & Lyrik").artists.map { it.name } shouldContainExactly
            listOf("Agnes Hapsari", "Charlotte Joerges", "Nico Deppisch")
        events.getValue("Noche de Tango").artists.map { it.name } shouldContainExactly listOf("Julian Badaruta", "Judy Ruks")
        events.getValue("SAINTS - Sechs Heilige, sechs Lieder, eine Nachtwache").artists.map { it.name } shouldContainExactly listOf("Sunny Doom")
        events.getValue("Lieder und Texte zum Shoa-Gedenktag").artists.map { it.name } shouldContainExactly listOf("GofenbergChor")
        events.keys.filter { it.startsWith("Beethoven") }.shouldBeEmpty()
    }

    @Test
    fun `marks a night with free entry as free`() {
        val event = events(3, page3).first { it.title == "Lieder und Texte zum Shoa-Gedenktag" }

        event.free shouldBe true
        event.pricePresale.shouldBeNull()
    }

    @Test
    fun `walks to the next widget page until the last`() {
        scraper.nextPage(fixtureDocument("apostelpaulus/apostelpaulus-page1.html", page1), page1) shouldBe
            "https://widget.churchdesk.com/de/w/2659/event/465RgMSbRi5g/2/-"
        val last = "https://widget.churchdesk.com/de/w/2659/event/465RgMSbRi5g/4/-"
        scraper.nextPage(fixtureDocument("apostelpaulus/apostelpaulus-page4.html", last), last).shouldBeNull()
    }

    @Test
    fun `a page without the widget data has no events and no next page`() {
        val document = Jsoup.parse("<html><body></body></html>", page1)

        scraper.scrape(document, page1).shouldBeEmpty()
        scraper.nextPage(document, page1).shouldBeNull()
    }
}
