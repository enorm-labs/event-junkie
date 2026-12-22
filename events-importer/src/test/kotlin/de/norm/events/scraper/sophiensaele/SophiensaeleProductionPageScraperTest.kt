package de.norm.events.scraper.sophiensaele

import de.norm.events.event.EventStatus
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldStartWith
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Duration
import java.time.LocalDate
import java.time.LocalTime

class SophiensaeleProductionPageScraperTest {
    private val scraper = SophiensaeleProductionPageScraper()
    private val page = "https://sophiensaele.com/de/stueck/clowns-in-flames"
    private val production = scraper.scrape(fixtureDocument("sophiensaele/sophiensaele-clowns-in-flames.html", page)).shouldNotBeNull()

    @Test
    fun `reads the text, the image, the run time and the prices`() {
        production.description.shouldNotBeNull() shouldStartWith "Dieses Krankenhaus haben die Clowns übernommen"
        production.imageUrl shouldBe "https://sophiensaele.com/thumbnail/2048/1536/1/70/0/13793.jpg"
        production.duration shouldBe Duration.ofMinutes(60)
        production.lowestPrice shouldBe BigDecimal("10")
        production.priceNote shouldBe "10€/15€/20€/25€"
        production.performances.size shouldBe 4
    }

    @Test
    fun `gives a performance its end time and prices`() {
        val event =
            production.applyTo(
                ScrapedEvent(
                    title = "Hendrik Quast: Clowns in Flames",
                    eventDate = LocalDate.of(2027, 2, 3),
                    startTime = LocalTime.of(19, 0),
                    sourceUrl = page,
                    sourceId = "sophiensaele:1"
                )
            )

        event.endTime shouldBe LocalTime.of(20, 0)
        event.endDate shouldBe LocalDate.of(2027, 2, 3)
        event.pricePresale shouldBe BigDecimal("10")
        event.priceNote shouldBe "10€/15€/20€/25€"
        event.soldOut shouldBe false
        event.status shouldBe EventStatus.SCHEDULED.name
    }

    @Test
    fun `keeps a free event without a price`() {
        val talkPage = "https://tanztage.sophiensaele.com/de/stueck/burnout-appreciation-day-from-awareness-to-structural-change"
        val talk = scraper.scrape(fixtureDocument("sophiensaele/sophiensaele-burnout-appreciation-day.html", talkPage)).shouldNotBeNull()
        val event =
            talk.applyTo(
                ScrapedEvent(
                    title = "Burnout",
                    eventDate = LocalDate.of(2027, 1, 20),
                    startTime = LocalTime.of(19, 0),
                    sourceUrl = talkPage,
                    sourceId = "sophiensaele:2",
                    free = true
                )
            )

        event.pricePresale shouldBe null
        event.endTime shouldBe LocalTime.of(21, 30)
        event.description.shouldNotBeNull()
    }

    @Test
    fun `reads the English text from the English page`() {
        val english = fixtureDocument("sophiensaele/sophiensaele-clowns-in-flames-en.html", "https://sophiensaele.com/en/stueck/clowns-in-flames")

        scraper.description(english).shouldNotBeNull() shouldStartWith "The clowns have taken over"
    }
}
