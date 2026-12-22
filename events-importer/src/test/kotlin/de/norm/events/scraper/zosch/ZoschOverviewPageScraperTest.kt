package de.norm.events.scraper.zosch

import de.norm.events.event.ArtistRole
import de.norm.events.scraper.ScrapeFailureReason
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.fixtureDocument
import de.norm.events.scraper.scrapeFailureReason
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.LocalTime

/** Unit tests for [ZoschOverviewPageScraper], against a saved copy of the real start page. */
class ZoschOverviewPageScraperTest {
    private val scraper = ZoschOverviewPageScraper()
    private val baseUrl = "https://www.zosch-berlin.de/"

    private val events: List<ScrapedEvent> by lazy {
        scraper.scrape(fixtureDocument("zosch/zosch-overview.html", baseUrl), baseUrl)
    }

    /** One night in the accordion markup; [bodyId] null leaves the collapse body without an id. */
    private fun night(
        id: String = "e20261105",
        bodyId: String? = id,
        category: String = "Musik",
        time: String = "20:00:00 Uhr",
        title: String = "Insaiter Jazz Trio"
    ) = Jsoup.parse(
        """
        <div class="eventContainer"><div class="event accordion-item">
          <div class="eventHeader accordion-header">
            <div class="subHeader accordion-button" data-bs-toggle="collapse" data-bs-target="#$id">
              <span class="ms-2">Do.</span><span class="ms-2">05.11.2026</span><span class="ms-2">$time</span>
              <div class="category">$category</div></div>
            <div class="theme"><h7>Jazz</h7></div>
            <div class="title"><div class="ms-2 p-0"> $title </div></div>
          </div>
          <div ${bodyId?.let { "id=\"$it\" " }.orEmpty()}class="eventContent accordion-collapse collapse">
            <div class="accordion-body"><div class="subtitle"><h6>swing</h6></div></div></div>
        </div></div>
        """.trimIndent(),
        baseUrl
    )

    @Test
    fun `scrape reads every night on the page`() {
        // #3929: the accordion markup of 2026-10-24 skipped all 15.
        events shouldHaveSize 15
        events.first().eventDate shouldBe LocalDate.of(2026, 10, 28)
        events.last().eventDate shouldBe LocalDate.of(2026, 12, 30)
    }

    @Test
    fun `scrape maps a fully populated night`() {
        val event = events.single { it.eventDate == LocalDate.of(2026, 10, 29) }

        event.title shouldBe "Jazzformation Just Friends"
        event.subtitle shouldBe "Jazzstandards"
        event.genre shouldBe "Jazz"
        event.eventType shouldBe "CONCERT"
        event.startTime shouldBe LocalTime.of(20, 0)
        event.imageUrl shouldBe "https://www.zosch-berlin.de/storage/images/F53KX1nzsG9g4xVCs62MDq7oTvbXIhsCm1fBoQsU.jpg"
        event.sourceUrl shouldBe baseUrl
        event.sourceId shouldBe "zosch:2026-10-29-jazzformation-just-friends"
        event.ticketUrl.shouldBeNull()
        event.artists shouldContainExactly listOf(ScrapedArtist(name = "Jazzformation Just Friends", role = ArtistRole.HEADLINER, titleDerived = true))
    }

    @Test
    fun `the year comes from the body id, across the turn of the year`() {
        val event = scraper.scrape(night(id = "e20270107"), baseUrl).single()

        event.eventDate shouldBe LocalDate.of(2027, 1, 7)
    }

    @Test
    fun `the date falls back to the header's collapse target`() {
        scraper.scrape(night(bodyId = null), baseUrl).single().eventDate shouldBe LocalDate.of(2026, 11, 5)
    }

    @Test
    fun `skips the house's break notice (event 20728)`() {
        scraper.scrape(night(id = "e20270113", title = "Programm pausiert"), baseUrl).shouldBeEmpty()
        scraper.scrape(night(title = "Winterpause"), baseUrl).shouldBeEmpty()
        scraper.scrape(night(title = "geschlossen"), baseUrl).shouldBeEmpty()
    }

    @Test
    fun `a clock with or without seconds is read`() {
        scraper.scrape(night(time = "19:30:00 Uhr"), baseUrl).single().startTime shouldBe LocalTime.of(19, 30)
        scraper.scrape(night(time = "19:30 Uhr"), baseUrl).single().startTime shouldBe LocalTime.of(19, 30)
    }

    @Test
    fun `a night without a printed time has no start time`() {
        scraper
            .scrape(night(time = ""), baseUrl)
            .single()
            .startTime
            .shouldBeNull()
    }

    @Test
    fun `a reading and a party take their own types`() {
        scraper.scrape(night(category = "Lesung"), baseUrl).single().eventType shouldBe "READING"
        scraper.scrape(night(category = "Party"), baseUrl).single().eventType shouldBe "PARTY"
    }

    @Test
    fun `a night without a dated body id or a title is skipped`() {
        scraper.scrape(night(id = "eventContent"), baseUrl).shouldBeEmpty()
        scraper.scrape(night(title = ""), baseUrl).shouldBeEmpty()
    }

    @Test
    fun `an empty programme yields no nights`() {
        val page = Jsoup.parse("""<div class="row"><div class="eventContainer accordion" id="eventAccordion"></div></div>""", baseUrl)
        scraper.scrape(page, baseUrl).shouldBeEmpty()
    }

    @Test
    fun `a page without the programme container fails the run and names the page`() {
        // #4952: the clusters were served a 6 KB page with no programme, and the run read SUCCESS with 0 nights.
        val page = Jsoup.parse("<html><head><title>Zosch Events</title></head><body><p>Kontakt</p></body></html>", baseUrl)
        val error = shouldThrow<IllegalStateException> { scraper.scrape(page, baseUrl) }
        error.message shouldContain "title 'Zosch Events'"
        scrapeFailureReason(error) shouldBe ScrapeFailureReason.PARSE
    }
}
