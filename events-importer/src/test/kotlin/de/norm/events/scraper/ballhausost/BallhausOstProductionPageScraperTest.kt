package de.norm.events.scraper.ballhausost

import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.kotest.matchers.string.shouldStartWith
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Duration
import java.time.LocalDate
import java.time.LocalTime

class BallhausOstProductionPageScraperTest {
    private val scraper = BallhausOstProductionPageScraper()
    private val page = "https://www.ballhausost.de/produktion/elektrik/"
    private val production = scraper.scrape(fixtureDocument("ballhausost/ballhaus-ost-elektrik.html", page)).shouldNotBeNull()

    @Test
    fun `reads the text, the photo, the room, the run time and the prices`() {
        val description = production.description.shouldNotBeNull()
        description shouldStartWith "»Elektrik«, eine autonome Musik- und Tanzperformance von La Cage."
        description shouldNotContain "Konzept, Regie"
        production.imageUrl shouldBe "https://www.ballhausost.de/wp-content/uploads/2026/12/Elektrik_ThomasDumontLaCage1-e1796823364707.jpg"
        production.ticketUrl shouldBe "https://ballhaus-ost.reservix.de/p/reservix/group/559434"
        production.room shouldBe "Saal"
        production.duration shouldBe Duration.ofMinutes(60)
        production.regularPrice shouldBe BigDecimal("15")
        production.priceNote shouldBe "20 | 15 | 10 Euro"
    }

    @Test
    fun `reads a single price and a run time in hours`() {
        val concertPage = "https://www.ballhausost.de/produktion/release-konzert-jonathan-binhack/"
        val concert = scraper.scrape(fixtureDocument("ballhausost/ballhaus-ost-release-konzert.html", concertPage)).shouldNotBeNull()

        concert.regularPrice shouldBe BigDecimal("15")
        concert.priceNote shouldBe "15 Euro"
        concert.duration shouldBe Duration.ofHours(4)
        concert.room shouldBe "Side-Quest-Bühne"
    }

    @Test
    fun `reads the regular price from a scale with a second reduction`() {
        val longScale = "https://www.ballhausost.de/produktion/mehr-als-eine-frau/"
        val production = scraper.scrape(fixtureDocument("ballhausost/ballhaus-ost-mehr-als-eine-frau.html", longScale)).shouldNotBeNull()

        production.priceNote shouldBe "20 | 15 | 10 | 7 Euro"
        production.regularPrice shouldBe BigDecimal("15")
    }

    @Test
    fun `gives a performance its end, room, shop and price`() {
        val event =
            production.applyTo(
                ScrapedEvent(
                    title = "Elektrik",
                    eventDate = LocalDate.of(2027, 1, 22),
                    startTime = LocalTime.of(20, 0),
                    sourceUrl = page,
                    sourceId = "ballhaus_ost:elektrik-2027-01-22-2000"
                )
            )

        event.endTime shouldBe LocalTime.of(21, 0)
        event.endDate shouldBe LocalDate.of(2027, 1, 22)
        event.room shouldBe "Saal"
        event.ticketUrl shouldBe "https://ballhaus-ost.reservix.de/p/reservix/group/559434"
        event.pricePresale shouldBe BigDecimal("15")
    }

    @Test
    fun `reads the English text`() {
        val english = fixtureDocument("ballhausost/ballhaus-ost-elektrik-en.html", "$page?lang=en")

        scraper.description(english).shouldNotBeNull() shouldContain "an autonomous music and dance performance by La Cage"
    }
}
