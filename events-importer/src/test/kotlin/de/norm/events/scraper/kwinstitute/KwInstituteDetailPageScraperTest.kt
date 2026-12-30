package de.norm.events.scraper.kwinstitute

import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldStartWith
import org.junit.jupiter.api.Test
import java.time.LocalTime

class KwInstituteDetailPageScraperTest {
    private val scraper = KwInstituteDetailPageScraper()
    private val concertUrl = "https://www.kw-berlin.de/en/events/703863457-concert"
    private val readingUrl = "https://www.kw-berlin.de/en/events/lauryn-youden-gravel-soaked-ribbon"

    @Test
    fun `reads a sold-out concert page`() {
        val event = scraper.scrape(fixtureDocument("kwinstitute/kw-detail-concert-en.html", concertUrl), concertUrl)!!
        event.title shouldBe "7038634357"
        event.description.orEmpty() shouldStartWith "Recording and performing under the alias 7038634357"
        event.description.orEmpty() shouldContain "_Waterfall Horizon_"
        event.room shouldBe "4th floor"
        event.doorsTime shouldBe LocalTime.of(19, 45)
        event.soldOut shouldBe true
        event.free shouldBe false
        event.ticketUrl.shouldBeNull()
        event.imageUrl shouldBe "https://www.kw-berlin.de/images/09.01._Concert_703_Neo_Gibson_Portrait._Photo_Carter_Seddon.webp?w=4000"
    }

    @Test
    fun `reads a free event with a registration link`() {
        val event = scraper.scrape(fixtureDocument("kwinstitute/kw-detail-reading-en.html", readingUrl), readingUrl)!!
        event.title shouldBe "Lauryn Youden"
        event.subtitle shouldBe "gravel-soaked ribbon"
        event.free shouldBe true
        event.soldOut shouldBe false
        event.priceNote.shouldBeNull()
        event.room shouldBe "front house"
        event.doorsTime shouldBe LocalTime.of(16, 30)
        event.ticketUrl shouldBe "https://www.tickettailor.com/events/kwinstituteforcontemporaryart/2572870"
    }

    @Test
    fun `reads the German page's description`() {
        val germanUrl = "https://www.kw-berlin.de/de/veranstaltungen/703863457-konzert"
        val description = scraper.description(fixtureDocument("kwinstitute/kw-detail-concert-de.html", germanUrl))
        description.orEmpty() shouldContain "7038634357"
        description.orEmpty() shouldBe description.orEmpty().trim()
    }
}
