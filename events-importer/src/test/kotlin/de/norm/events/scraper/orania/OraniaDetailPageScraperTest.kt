package de.norm.events.scraper.orania

import de.norm.events.common.stripMarkupOrNull
import de.norm.events.scraper.UNRESOLVED_EVENT_DATE
import de.norm.events.scraper.fixtureDocument
import de.norm.events.scraper.paragraphText
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.kotest.matchers.string.shouldStartWith
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test

class OraniaDetailPageScraperTest {
    private val scraper = OraniaDetailPageScraper()
    private val url = "https://orania.berlin/oraniaconcerts/event/event/matti-klein-tayfun-schulzke-20261002"

    private fun scrape() = scraper.scrape(fixtureDocument("orania/orania-detail.html", url), url)

    @Test
    fun `reads the biography without the teaser the listing already carries`() {
        val description = scrape().shouldNotBeNull().description.shouldNotBeNull()

        description shouldStartWith "The duo of reputed pianist Matti Klein and renowned percussionist Tayfun Schulzke"
        description shouldNotContain "Piano meets Percussion"
    }

    @Test
    fun `reads the full-size photo the thumbnail links to`() {
        scrape().shouldNotBeNull().imageUrl shouldBe
            "https://orania.berlin/fileadmin/Concerts/2025_Herbst/MattiKlein_meets_TayfunSchulzke__c_RubenBauer3.jpg"
    }

    @Test
    fun `leaves the date to the listing and keys the event as the listing does`() {
        val event = scrape().shouldNotBeNull()

        event.title shouldBe "Matti Klein & Tayfun Schulzke"
        event.eventDate shouldBe UNRESOLVED_EVENT_DATE
        event.sourceId shouldBe "orania:matti-klein-tayfun-schulzke-20261002"
    }

    @Test
    fun `returns null for a page without the event block`() {
        scraper.scrape(Jsoup.parse("<html><body><h1>Orania</h1></body></html>", url), url).shouldBeNull()
    }

    // The venue sets the songs and the film in italic where the prose names them (#6023).
    @Test
    fun `keeps the italic of the biography`() {
        val pageUrl = "https://orania.berlin/oraniaconcerts/event/event/a-charlie-brown-christmas-with-the-carolyn-del-rosario-trio-20261211-1"
        val description = scraper.scrape(fixtureDocument("orania/orania-detail-charlie-brown.html", pageUrl), pageUrl)?.description.shouldNotBeNull()

        description shouldContain "the beloved Peanuts classic _A Charlie Brown Christmas_."
        description shouldContain "including _Christmas Is Coming_, _Linus and Lucy_, _Skating_, _Christmas Time Is Here_, and more"
        description shouldNotContain "Thoughtful themes"
    }

    // Every fixture strips to the words it stored before #6023, however the words are spaced.
    @Test
    fun `strips the markup to the plain biography stored before`() {
        FIXTURES.forEach { fixture ->
            val content = fixtureDocument("orania/$fixture", url).selectFirst("div.calendarize")!!
            val before =
                content
                    .select(".text p")
                    .filterNot { paragraph -> paragraph.text() == paragraph.selectFirst("strong")?.text() }
                    .paragraphText()
            stripMarkupOrNull(scraper.parseDescription(content))?.replace(SPACING, " ") shouldBe before?.replace(SPACING, " ")
        }
    }

    private companion object {
        val SPACING = Regex("""\s+""")
        val FIXTURES =
            listOf(
                "orania-detail.html",
                "orania-detail-agita-rando-de.html",
                "orania-detail-agita-rando-en.html",
                "orania-detail-charlie-brown.html"
            )
    }
}
