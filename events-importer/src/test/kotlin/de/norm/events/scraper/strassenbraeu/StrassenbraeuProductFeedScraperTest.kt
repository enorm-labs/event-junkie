package de.norm.events.scraper.strassenbraeu

import de.norm.events.event.EventType
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.fixtureText
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

class StrassenbraeuProductFeedScraperTest {
    private val upcoming = fixtureText("strassenbraeu/strassenbraeu-upcoming-events.json")

    @Test
    fun `the jazz jam is Ausschank 2's, dated by its title and the weekday in its text`() {
        val jam = scrape(StrassenbraeuBar.AUSSCHANK_2, upcoming).single()

        jam.title shouldBe "Jazz Jam am Görli"
        jam.eventDate shouldBe LocalDate.of(2027, 1, 14)
        jam.startTime shouldBe LocalTime.of(19, 30)
        jam.endTime shouldBe LocalTime.of(22, 0)
        jam.eventType shouldBe EventType.CONCERT.name
        jam.free shouldBe true
        jam.pricePresale.shouldBeNull()
        jam.ticketUrl.shouldBeNull()
        jam.sourceUrl shouldBe "https://strassenbraeu.de/products/jazz-jam-am-gorli-22-oktober"
        jam.sourceId shouldBe "strassenbraeu_ausschank_2:jazz-jam-am-gorli-22-oktober-2027-01-14"
        jam.imageUrl shouldBe "https://cdn.shopify.com/s/files/1/0555/9405/7898/files/WhatsApp_Image_2026-12-13_at_14.07.17.jpg"
        jam.artists shouldBe listOf(ScrapedArtist("Rudi Jazzikowski"))
        jam.description.shouldNotBeNull() shouldContain "Open Jam Session"
    }

    @Test
    fun `the Taproom's source leaves out a product that names Ausschank 2`() {
        scrape(StrassenbraeuBar.TAPROOM, upcoming).shouldBeEmpty()
    }

    @Test
    fun `a product that names no bar is the Taproom's, with its price, shop link and sold-out state`() {
        val takeover = scrape(StrassenbraeuBar.TAPROOM, product("Tap Takeover – 9. Januar", "Am Samstag, den 9. Januar ab 18:00 Uhr.", "15.00")).single()

        takeover.title shouldBe "Tap Takeover"
        takeover.eventDate shouldBe LocalDate.of(2027, 1, 9)
        takeover.startTime shouldBe LocalTime.of(18, 0)
        takeover.endTime.shouldBeNull()
        takeover.eventType shouldBe EventType.OTHER.name
        takeover.pricePresale shouldBe BigDecimal("15.00")
        takeover.ticketUrl shouldBe "https://strassenbraeu.de/products/tap-takeover"
        takeover.free shouldBe false
        takeover.soldOut shouldBe true
        scrape(StrassenbraeuBar.AUSSCHANK_2, product("Tap Takeover – 9. Januar", "Am Samstag, den 9. Januar.", "15.00")).shouldBeEmpty()
    }

    @Test
    fun `a booking product with no date, a brewing course or a tasting, is skipped`() {
        val experiences = fixtureText("strassenbraeu/strassenbraeu-events.json")

        scrape(StrassenbraeuBar.TAPROOM, experiences).shouldBeEmpty()
        scrape(StrassenbraeuBar.AUSSCHANK_2, experiences).shouldBeEmpty()
    }

    @Test
    fun `a feed that is not JSON yields nothing`() {
        scrape(StrassenbraeuBar.TAPROOM, "<html>").shouldBeEmpty()
    }

    private fun scrape(
        bar: StrassenbraeuBar,
        json: String
    ) = StrassenbraeuProductFeedScraper(bar, CLOCK).scrape(json, FEED)

    /** One product, sold out, in the feed's shape. */
    private fun product(
        title: String,
        text: String,
        price: String
    ): String =
        """
        {"products": [{"handle": "tap-takeover", "title": "$title", "body_html": "<p>$text</p>",
          "variants": [{"price": "$price", "available": false}], "images": []}]}
        """.trimIndent()

    private companion object {
        const val FEED = "https://strassenbraeu.de/collections/upcoming-events/products.json"
        val CLOCK: Clock = Clock.fixed(Instant.parse("2026-12-29T12:00:00Z"), ZoneId.of("Europe/Berlin"))
    }
}
