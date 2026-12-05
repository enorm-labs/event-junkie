package de.norm.events.scraper.distel

import de.norm.events.common.stripMarkupOrNull
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldEndWith
import io.kotest.matchers.string.shouldNotContain
import io.kotest.matchers.string.shouldStartWith
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test

class DistelShowPageScraperTest {
    private val scraper = DistelShowPageScraper()
    private val url = "https://distel-berlin.de/spielplan/event/die-schmerztherapie/"

    @Test
    fun `reads the show text with its running time and the header photo`() {
        val show = scraper.scrape(fixtureDocument("distel/distel-show.html", url))

        show.description.shouldNotBeNull() shouldStartWith "Die kleinste GroKo aller Zeiten"
        show.description.shouldNotBeNull() shouldEndWith "inklusive 1 Pause"
        // Event 5984: each paragraph is set off by a blank line, so the page shows a gap.
        show.description
            .shouldNotBeNull()
            .split("\n\n")
            .size shouldBeGreaterThan 1
        show.description.shouldNotBeNull() shouldNotContain "\n\n\n"
        show.imageUrl shouldBe "https://distel-berlin.de/assets/images/1/2560-1080-3-programme-a8d62d51.jpg"
    }

    @Test
    fun `bills the cast a guest show names under LINE UP`() {
        val show =
            scraper.scrape(
                fixtureDocument("distel/distel-show-line-up.html", "https://distel-berlin.de/spielplan/event/schnack-stand-up-schnack-allstars-07-2026/")
            )

        show.lineup shouldBe listOf("Alex Stoldt", "Roger G", "Karo Bender", "Falk Pyrczek", "Yannick de la Peche")
    }

    @Test
    fun `bills nobody from an ensemble show's prose`() {
        scraper.scrape(fixtureDocument("distel/distel-show.html", url)).lineup.shouldBeEmpty()
    }

    @Test
    fun `reads nothing from a page without the show block`() {
        val show = scraper.scrape(Jsoup.parse("<html><body></body></html>", url))

        show.description.shouldBeNull()
        show.imageUrl.shouldBeNull()
    }

    // The venue bolds a show's title or an author's name in the prose; this page bolds its cast and its link (#6023).
    @Test
    fun `keeps the bold of the show text`() {
        val show =
            scraper.scrape(
                fixtureDocument("distel/distel-show-line-up.html", "https://distel-berlin.de/spielplan/event/schnack-stand-up-schnack-allstars-07-2026/")
            )

        show.description.shouldNotBeNull() shouldContain "**LINE UP**\n**Alex Stoldt, Roger G, Karo Bender, Falk Pyrczek & Yannick de la Peche**"
        show.description shouldContain "Weitere Infos unter **www.schnackstandup.de**"
    }

    // Every fixture strips to the words it stored before #6023. A `<br>` inside a paragraph is a line break now, where
    // it was a space, so the comparison ignores how the words are spaced.
    @Test
    fun `strips the markup to the plain text stored before`() {
        listOf("distel-show.html", "distel-show-line-up.html").forEach { fixture ->
            val reader = fixtureDocument("distel/$fixture", url).selectFirst(".mod_event_reader .event_full")!!
            val before =
                reader
                    .select(".text .ce_text p, .text .times")
                    .map { it.text().trim() }
                    .filter { it.isNotEmpty() }
                    .joinToString("\n\n")
            stripMarkupOrNull(scraper.text(reader))?.replace(SPACING, " ") shouldBe before.replace(SPACING, " ")
        }
    }

    private companion object {
        val SPACING = Regex("""\s+""")
    }
}
