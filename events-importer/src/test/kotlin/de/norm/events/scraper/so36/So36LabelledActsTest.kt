package de.norm.events.scraper.so36

import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

/** The acts [So36DetailPageScraper] reads from labelled lists in `.product_description` (event 22299). */
class So36LabelledActsTest {
    private val scraper = So36DetailPageScraper()
    private val concertUrl = "https://www.so36.com/produkte/95201-tickets-poison-ruin-so36-berlin-am-09-07-2026"

    @Test
    fun `bills the acts listed under Performers and Music labels, not the night's name, as event 22299`() {
        val document = fixtureDocument("so36/so36-detail-concert.html", concertUrl)
        document.selectFirst(".product_description")!!.html(HOOCHIE_KOO)

        val event = scraper.scrape(document, concertUrl).shouldNotBeNull()

        event.artists.map { it.name } shouldBe
            listOf(
                "Cadbury Parfait (GB)",
                "Evilyn Frantic",
                "Bella & The Bizarre",
                "DJ Don Rogall & the Hoochie Krew",
                "Rasp Thorne",
                "Boris Blade",
                "Anita Drink"
            )
        event.artists.single { it.featuredWithPrevious }.name shouldBe "Rasp Thorne"
    }
}
