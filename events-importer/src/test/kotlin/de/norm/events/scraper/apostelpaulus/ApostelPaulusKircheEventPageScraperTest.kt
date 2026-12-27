package de.norm.events.scraper.apostelpaulus

import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldStartWith
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.time.LocalDate

class ApostelPaulusKircheEventPageScraperTest {
    private val scraper = ApostelPaulusKircheEventPageScraper()
    private val gospelUrl = "https://www.ev-apg.de/b/harlem-gospel-night-57053495"
    private val candlelightUrl = "https://www.ev-apg.de/b/candlelight-konzert-tribut-an-linkin-park-65322811"
    private val meditatioUrl = "https://www.ev-apg.de/b/meditatio-67604131"

    private fun event(url: String) =
        ScrapedEvent(title = "Event", eventDate = LocalDate.of(2026, 12, 18), sourceUrl = url, sourceId = "apostel_paulus_kirche:1")

    @Test
    fun `reads the whole text and the promoter it credits`() {
        val page = fixtureDocument("apostelpaulus/apostelpaulus-harlem-gospel-night.html", gospelUrl)

        val enriched = scraper.scrape(event(gospelUrl), page).shouldNotBeNull()

        enriched.description.shouldNotBeNull() shouldStartWith "Wenn die Schöneberger Straßen"
        enriched.description.shouldNotBeNull() shouldContain "Genießen Sie wahren Gospel"
        enriched.promoters shouldContainExactly listOf("FRANZHANS 06")
        enriched.ticketUrl.shouldBeNull()
    }

    @Test
    fun `takes the ticket shop link as the ticket URL`() {
        val page = fixtureDocument("apostelpaulus/apostelpaulus-candlelight-linkin-park.html", candlelightUrl)

        val enriched = scraper.scrape(event(candlelightUrl), page).shouldNotBeNull()

        enriched.ticketUrl shouldBe "https://feverup.com/m/140282"
        enriched.promoters.shouldBeEmpty()
    }

    @Test
    fun `takes an eventim-light link as the ticket URL, as MEDITATIO's event 18377`() {
        val page = fixtureDocument("apostelpaulus/apostelpaulus-meditatio.html", meditatioUrl)

        val enriched = scraper.scrape(event(meditatioUrl), page).shouldNotBeNull()

        enriched.ticketUrl shouldBe "https://www.eventim-light.com/de/a/68c2c5418a74200d720aa849/s/6a818368399f408f1701942d"
    }

    @Test
    fun `a page without the text yields nothing`() {
        scraper.scrape(event(gospelUrl), Jsoup.parse("<html><body></body></html>", gospelUrl)).shouldBeNull()
    }
}
