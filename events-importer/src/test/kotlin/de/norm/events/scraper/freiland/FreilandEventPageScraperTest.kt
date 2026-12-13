package de.norm.events.scraper.freiland

import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test

/** Unit tests for [FreilandEventPageScraper], against saved event pages. */
class FreilandEventPageScraperTest {
    private val scraper = FreilandEventPageScraper()

    @Test
    fun `the poster is resolved against the site`() {
        scraper.scrape(fixtureDocument("freiland/freiland-potshow.html", POTSHOW))?.imageUrl shouldBe
            "https://www.freiland-potsdam.de/storage/uploads/event/417/potshow_1796735145.png"
    }

    @Test
    fun `a page without a poster reads, with no image`() {
        val page = scraper.scrape(fixtureDocument("freiland/freiland-take-off.html", TAKE_OFF))

        page shouldBe FreilandEventPage(imageUrl = null)
    }

    @Test
    fun `a page without the payload is null`() {
        scraper.scrape(Jsoup.parse("<main></main>", POTSHOW)).shouldBeNull()
    }

    private companion object {
        const val POTSHOW = "https://www.freiland-potsdam.de/de/event/417/potshow-im-januar/2027-01-06"
        const val TAKE_OFF = "https://www.freiland-potsdam.de/de/event/413/take-off/2027-01-09"
    }
}
