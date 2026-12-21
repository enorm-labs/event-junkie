package de.norm.events.scraper.friedrichstadtpalast

import de.norm.events.event.EventType
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldStartWith
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.time.LocalDate

class FriedrichstadtPalastShowPageScraperTest {
    private val scraper = FriedrichstadtPalastShowPageScraper()

    private fun show(slug: String): ScrapedEvent {
        val url = "https://www.palast.berlin/show/$slug/"
        return scraper.scrape(fixtureDocument("friedrichstadtpalast/friedrichstadtpalast-show-$slug.html", url), url).shouldNotBeNull()
    }

    @Test
    fun `a Grand Show is one run from its first listed day to its last`() {
        val show = show("blinded-by-delight")

        show.title shouldBe "BLINDED by DELIGHT"
        show.eventType shouldBe EventType.SHOW.name
        show.eventDate shouldBe LocalDate.of(2026, 12, 22)
        show.endDate shouldBe LocalDate.of(2027, 7, 3)
        show.startTime.shouldBeNull()
        show.endTime.shouldBeNull()
        show.artists.shouldBeEmpty()
        show.sourceId shouldBe "friedrichstadtpalast:show-blinded-by-delight"
        show.description.shouldNotBeNull() shouldStartWith "Die einzigartige Grand Show BLINDED by DELIGHT"
        show.imageUrl shouldBe "https://www.palast.berlin/wp-content/uploads/2024/11/2025-04-29-bbd-logoleiste-1080x1080px.jpg"
    }

    @Test
    fun `a show still to open has its title although its heading is empty`() {
        val show = show("the-future-was-glamourous")

        show.title shouldBe "The Future Was GLAMOUROUS"
        show.eventDate shouldBe LocalDate.of(2027, 9, 23)
        show.endDate shouldBe LocalDate.of(2027, 12, 31)
    }

    @Test
    fun `the last listed day alone has no end date`() {
        val page = Jsoup.parse("""<meta property="og:title" content="X - Friedrichstadt-Palast Berlin"><div data-events-day="2027-07-03"></div>""")

        val show = scraper.scrape(page, "https://www.palast.berlin/show/x/").shouldNotBeNull()

        show.eventDate shouldBe LocalDate.of(2027, 7, 3)
        show.endDate.shouldBeNull()
    }

    @Test
    fun `a page that lists no day is skipped`() {
        val page = Jsoup.parse("""<meta property="og:title" content="X - Friedrichstadt-Palast Berlin">""")

        scraper.scrape(page, "https://www.palast.berlin/show/x/").shouldBeNull()
    }

    @Test
    fun `the menu's Grand Shows are linked once each and the Young Show is left out`() {
        val menu =
            """
            <a href="/show/blinded-by-delight/">BLINDED <em>by</em> DELIGHT Grand Show</a>
            <a href="/show/spooky/">SPOOKY Charlottenburg Young Show</a>
            <a href="/show/the-future-was-glamourous">The Future Was GLAMOUROUS Grand Show</a>
            <a href="/show/blinded-by-delight">BLINDED <em>by</em> DELIGHT Grand Show</a>
            <a href="/show/spooky/">Mehr erfahren</a>
            """.trimIndent()

        scraper.showUrls(Jsoup.parse(menu, "https://www.palast.berlin/gastspiele/")) shouldContainExactly
            listOf("https://www.palast.berlin/show/blinded-by-delight/", "https://www.palast.berlin/show/the-future-was-glamourous")
    }
}
