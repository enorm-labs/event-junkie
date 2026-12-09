package de.norm.events.scraper.ufafabrik

import de.norm.events.common.stripMarkupOrNull
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldEndWith
import io.kotest.matchers.string.shouldNotContain
import io.kotest.matchers.string.shouldStartWith
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test

/** Unit tests for [UfaFabrikEventPageScraper]: the blurb, and a ticket link written into it. */
class UfaFabrikEventPageScraperTest {
    private val scraper = UfaFabrikEventPageScraper()
    private val url = "https://ufafabrik.de/veranstaltung/40877/ahmet-bozkus"

    private fun scrapeBody(body: String): ScrapedEvent? =
        scraper.scrape(Jsoup.parse("""<article><div class="field--name-body">$body</div></article>""", url), url)

    @Test
    fun `a Ticketlink line becomes the ticket link and leaves the blurb`() {
        val event = scraper.scrape(fixtureDocument("ufafabrik/ufafabrik-detail-ahmet-bozkus.html", url), url)!!
        event.ticketUrl shouldBe "https://www.tickettailor.com/events/dwjmm/2315670"
        val description = event.description.orEmpty()
        description shouldNotContain "Ticketlink"
        description shouldEndWith "Instagram: https://www.instagram.com/ahmetbozkus"
    }

    @Test
    fun `the anchor after the label wins over its text, which stays in the blurb`() {
        val event = scrapeBody("""<p>Ein Abend.</p><p>Ticketlink: <a href="https://shop.example/tickets/1">hier</a></p>""")!!
        event.ticketUrl shouldBe "https://shop.example/tickets/1"
        event.description shouldBe "Ein Abend.\n\nTicketlink: hier"
    }

    @Test
    fun `a label in bold before the anchor counts`() {
        val event = scrapeBody("""<p>Ein Abend.</p><p><strong>Zum Ticket-Vorverkauf:</strong><a href="https://t.example/3"> https://t.example/3</a></p>""")!!
        event.ticketUrl shouldBe "https://t.example/3"
        event.description shouldBe "Ein Abend."
    }

    @Test
    fun `a ticket line without a URL stays in the blurb and sets no link`() {
        val event = scrapeBody("""<p>Ein Abend.<br>Tickets: 20 Euro</p>""")!!
        event.ticketUrl.shouldBeNull()
        event.description shouldBe "Ein Abend.\nTickets: 20 Euro"
    }

    @Test
    fun `a URL written as plain text is read from the line`() {
        val event = scrapeBody("""<p>Ein Abend.<br>Ticket-Link: https://shop.example/tickets/2</p>""")!!
        event.ticketUrl shouldBe "https://shop.example/tickets/2"
        event.description shouldBe "Ein Abend."
    }

    @Test
    fun `a move note set as a heading is read, and the link to the new date is not`() {
        val krumbiegel = "https://ufafabrik.de/veranstaltung/39793/sebastian-krumbiegel"
        val description = scraper.scrape(fixtureDocument("ufafabrik/ufafabrik-detail-krumbiegel.html", krumbiegel), krumbiegel)!!.description.orEmpty()
        description shouldStartWith "## Verlegt auf den 02.04.2027. Tickets behalten NICHT ihre Gültigkeit.\n\nSebastian Krumbiegel ist"
        description shouldNotContain "Link zum neuen Termin"
    }

    @Test
    fun `keeps a blank line between paragraphs, and a br in one as a line break (event 17140)`() {
        val event =
            scrapeBody(
                "<p>Am 12. und 13. Dezember laden wir ein.</p><p><strong>Wintergenuss für alle</strong><br>Glühwein und Waffeln.</p>"
            )!!
        event.description shouldBe "Am 12. und 13. Dezember laden wir ein.\n\n**Wintergenuss für alle**\nGlühwein und Waffeln."
    }

    @Test
    fun `a list's items are lines after a dash, in a paragraph of their own`() {
        val event =
            scrapeBody(
                "<p>Es spielen:</p><ul><li><strong>Anna</strong> – Gesang</li><li>Ben – Bass</li></ul><ul><li>Nur einer</li></ul><p>Danach Tanz.</p>"
            )!!
        event.description shouldBe "Es spielen:\n\n- **Anna** – Gesang\n- Ben – Bass\n\n- Nur einer\n\nDanach Tanz."
    }

    @Test
    fun `a show without the line has no ticket link`() {
        val event = scraper.scrape(fixtureDocument("ufafabrik/ufafabrik-detail-elsa.html", url), url)!!
        event.ticketUrl.shouldBeNull()
    }

    // The house bolds a label in the blurb (#6023).
    @Test
    fun `keeps the bold of the blurb`() {
        scraper.scrape(fixtureDocument("ufafabrik/ufafabrik-detail-elsa.html", url), url)!!.description.orEmpty() shouldContain "**ELSA besteht aus:**"
    }

    // Every show page strips to the blurb stored before #6023, whitespace aside.
    @Test
    fun `strips the markup to the plain blurb stored before`() {
        listOf("ahmet-bozkus", "elsa", "krumbiegel").forEach { name ->
            val document = fixtureDocument("ufafabrik/ufafabrik-detail-$name.html", url)
            val plain = UfaFabrikEventPageScraper(keepMarkup = false).scrape(document, url)?.description

            stripMarkupOrNull(scraper.scrape(document, url)?.description)?.collapsed() shouldBe plain?.collapsed()
        }
    }

    private fun String.collapsed() = replace(Regex("""\s+"""), " ").trim()

    @Test
    fun `a page with neither blurb nor ticket line yields nothing`() {
        scrapeBody("<p>Foto: Jane Doe</p>").shouldBeNull()
    }
}
