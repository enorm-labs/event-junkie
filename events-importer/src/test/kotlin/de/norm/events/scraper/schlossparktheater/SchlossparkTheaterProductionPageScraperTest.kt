package de.norm.events.scraper.schlossparktheater

import de.norm.events.common.stripMarkupOrNull
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.kotest.matchers.string.shouldStartWith
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test

class SchlossparkTheaterProductionPageScraperTest {
    private val scraper = SchlossparkTheaterProductionPageScraper()

    @Test
    fun `reads the production text up to the first rule`() {
        val url = "https://www.schlossparktheater.de/produktionen/putsch.html"

        val text = scraper.scrape(fixtureDocument("schlossparktheater/schlossparktheater-putsch.html", url))!!

        text shouldStartWith "Was passiert, wenn Satire zur Macht wird?\n\nKlara Milkowski ist witzig"
        text.split("\n\n").size shouldBe 4
        text shouldNotContain "Stroboskop"
        text shouldNotContain "Judith Richter"
    }

    // The house sets a quote and a note in italic (#6023).
    @Test
    fun `keeps the italic of the production text`() {
        val slug = "gayle-tufts-very-christmas"
        val text = scraper.scrape(fixtureDocument("schlossparktheater/schlossparktheater-$slug.html", page(slug)))!!

        text shouldContain "_Der Abend basiert auf dem Buch „Weihnacht at Tiffany‘s“._"
    }

    // Every production page strips to the text stored before #6023, whitespace aside.
    @Test
    fun `strips the markup to the plain text stored before`() {
        listOf("putsch", "gayle-tufts-very-christmas").forEach { slug ->
            val document = fixtureDocument("schlossparktheater/schlossparktheater-$slug.html", page(slug))
            val plain = SchlossparkTheaterProductionPageScraper(keepMarkup = false).scrape(document)

            stripMarkupOrNull(scraper.scrape(document))?.collapsed() shouldBe plain?.collapsed()
        }
    }

    private fun page(slug: String) = "https://www.schlossparktheater.de/produktionen/$slug.html"

    private fun String.collapsed() = replace(Regex("""\s+"""), " ").trim()

    @Test
    fun `a page without the production column yields nothing`() {
        scraper.scrape(Jsoup.parse("<html><body><p>Nicht gefunden</p></body></html>")).shouldBeNull()
    }
}
