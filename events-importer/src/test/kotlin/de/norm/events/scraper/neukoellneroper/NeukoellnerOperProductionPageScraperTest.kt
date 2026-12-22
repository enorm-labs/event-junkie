package de.norm.events.scraper.neukoellneroper

import de.norm.events.event.EventType
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotContain
import io.kotest.matchers.string.shouldStartWith
import org.junit.jupiter.api.Test
import java.time.LocalDate

class NeukoellnerOperProductionPageScraperTest {
    private val scraper = NeukoellnerOperProductionPageScraper()
    private val base = "https://www.neukoellneroper.de/performance/"

    private fun production(slug: String) = scraper.scrape(fixtureDocument("neukoellneroper/neukoellner-oper-$slug.html", "$base$slug/")).shouldNotBeNull()

    private fun row(slug: String) =
        ScrapedEvent(
            title = slug,
            eventType = EventType.SHOW.name,
            typeIsFallback = true,
            eventDate = LocalDate.of(2027, 1, 16),
            sourceUrl = "$base$slug/",
            sourceId = "neukoellner_oper:$slug-2027-01-16-2000"
        )

    @Test
    fun `reads the text up to the credits, the photo and the strapline`() {
        val blueHour = production("blue-hour")

        val description = blueHour.description.shouldNotBeNull()
        description shouldStartWith "Blau ist die Weite des Himmels"
        description shouldNotContain "Beteiligte"
        description shouldNotContain "SPRACHE"
        blueHour.imageUrl shouldBe "https://www.neukoellneroper.de/wp-content/uploads/2026/11/BLUE-HOUR_Key-Visual_16zu9-1-1100x619.png"
        blueHour.strapline shouldBe "Ein Verweilen in Blau"
    }

    @Test
    fun `reads a paragraph inside a group block`() {
        production("1984-2").description.shouldNotBeNull() shouldStartWith "George Orwells legendärer dystopischer Roman 1984"
    }

    @Test
    fun `reads the English text`() {
        val english = fixtureDocument("neukoellneroper/neukoellner-oper-blue-hour-en.html", "https://www.neukoellneroper.de/en/performance/blue-hour/")

        scraper.description(english).shouldNotBeNull() shouldStartWith "Blue is the vastness of the sky"
    }

    @Test
    fun `keeps a music-theatre night a show and types a Christmas concert`() {
        val show = production("blue-hour").applyTo(row("blue-hour")).shouldNotBeNull()
        show.eventType shouldBe EventType.SHOW.name
        show.subtitle shouldBe "Ein Verweilen in Blau"

        val concert = production("dark-christmas-david-bowie").applyTo(row("dark-christmas-david-bowie")).shouldNotBeNull()
        concert.eventType shouldBe EventType.CONCERT.name
        concert.typeIsFallback shouldBe false
    }

    @Test
    fun `drops a conference for theatre makers`() {
        production("in-bewegung").applyTo(row("in-bewegung")).shouldBeNull()
    }
}
