package de.norm.events.scraper.komoedie

import de.norm.events.event.EventType
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.kotest.matchers.string.shouldStartWith
import org.junit.jupiter.api.Test
import java.time.LocalDate

class KomoedieProductionPageScraperTest {
    private val scraper = KomoedieProductionPageScraper()
    private val page = "https://www.komoedie-berlin.de/produktionen/der-raub-der-sabinerinnen-2.html"
    private val production = scraper.scrape(fixtureDocument("komoedie/komoedie-der-raub-der-sabinerinnen.html", page)).shouldNotBeNull()

    @Test
    fun `reads the text up to the press quotes, and the first photo`() {
        val description = production.description.shouldNotBeNull()
        description shouldStartWith "Die neue Komödie am Kurfürstendamm wird mit Katharina Thalbachs"
        description shouldNotContain "Pressestimmen"
        description shouldNotContain "Sternstunde"
        production.imageUrl.shouldNotBeNull() shouldStartWith "https://www.komoedie-berlin.de/uploads/Der%20Raub%20der%20Sabinerinnen/01__"
        production.strapline shouldBe null
    }

    @Test
    fun `reads paragraphs wrapped in a row`() {
        val advent = "https://www.komoedie-berlin.de/produktionen/das-traditionelle-adventssingen-der-berlin-comedian-harmonists.html"
        val concert = scraper.scrape(fixtureDocument("komoedie/komoedie-adventssingen.html", advent)).shouldNotBeNull()

        val description = concert.description.shouldNotBeNull()
        description shouldStartWith "Das schon traditionelle Adventssingen"
        description shouldContain "Weihnachtsgeschichten"
    }

    @Test
    fun `types an untyped night from the strapline`() {
        val nutcracker = "https://www.komoedie-berlin.de/produktionen/nussknacker-und-maeusekoenig.html"
        val reading = scraper.scrape(fixtureDocument("komoedie/komoedie-nussknacker-und-maeusekoenig.html", nutcracker)).shouldNotBeNull()
        val event =
            ScrapedEvent(
                title = "Nussknacker und Mäusekönig",
                eventType = EventType.SHOW.name,
                typeIsFallback = true,
                eventDate = LocalDate.of(2027, 12, 27),
                sourceUrl = nutcracker,
                sourceId = "komoedie_am_kurfuerstendamm:4760"
            )

        reading.strapline shouldBe "Musikalische Lesung mit Katharina, Anna und Nellie Thalbach"
        val typed = reading.applyTo(event)
        typed.eventType shouldBe EventType.READING.name
        typed.typeIsFallback shouldBe false
        typed.description.shouldNotBeNull() shouldStartWith "Für Katharina Thalbach"
    }
}
