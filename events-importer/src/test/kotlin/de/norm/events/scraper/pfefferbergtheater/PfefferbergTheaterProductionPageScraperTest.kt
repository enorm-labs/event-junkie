package de.norm.events.scraper.pfefferbergtheater

import de.norm.events.common.stripMarkupOrNull
import de.norm.events.scraper.fixtureDocument
import de.norm.events.scraper.fixtureText
import de.norm.events.scraper.htmlParagraphText
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.kotest.matchers.string.shouldStartWith
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.math.BigDecimal

class PfefferbergTheaterProductionPageScraperTest {
    private val url = "https://pfefferberg-theater.de/spielplan/kalender/lesung-fil-01/"

    private val production by lazy {
        PfefferbergTheaterProductionPageScraper().scrape(fixtureDocument("pfefferbergtheater/pfefferbergtheater-production.html", url))
    }

    @Test
    fun `reads the whole text from the page, not the JSON-LD's cut`() {
        val description = stripMarkupOrNull(production.description).shouldNotBeNull()
        description shouldStartWith "Ausverkauft! Zusatztermin am 16.12."
        description shouldContain "Fil wuchs im Märkischen Viertel auf"
        description shouldNotContain "Rollstuhlfahrer"
        description shouldContain "\n\n" // a gap between the paragraphs (event 13949)
    }

    // The house bolds a quote and italicises a credit in its prose (#6023), and bolds two lead lines split by a break (#6073).
    @Test
    fun `keeps the bold and italic of the text`() {
        val description = production.description.shouldNotBeNull()
        description shouldStartWith "**Ausverkauft! Zusatztermin am 16.12.**\n\n**Fil präsentiert seine brandneue Show und viel mehr ...**\n\n"
        description shouldContain "**«Er ist echt gut, obwohl er lustig ist.»** (Hamburger Morgenpost)"
        description shouldContain "_Eine Veranstaltung von Literatur LIVE in Kooperation mitder Thalia Buchhandlung_"
    }

    @Test
    fun `strips the marked text to the plain one on every production page`() {
        PRODUCTION_PAGES.forEach { fixture ->
            val document = fixtureDocument("pfefferbergtheater/$fixture", url)
            val plain = htmlParagraphText(document.selectFirst("main .richtext")?.html())
            val marked = PfefferbergTheaterProductionPageScraper().scrape(document).description
            stripMarkupOrNull(marked)?.collapsed() shouldBe plain?.collapsed()
        }
    }

    // The house sets no-break spaces, and a marked span can end on one that the plain text kept.
    private fun String.collapsed() = replace(Regex("""[\s\u00a0]+"""), " ").trim()

    private fun audienceOf(fixture: String) = audienceOfPage(fixtureText("pfefferbergtheater/$fixture"))

    private fun audienceOfPage(html: String) = PfefferbergTheaterProductionPageScraper().scrape(Jsoup.parse(html, url)).childrensAudience

    @Test
    fun `reads a family or school show's audience line and no other`() {
        audienceOf("pfefferbergtheater-maerchen-family.html") shouldBe "Märchen für ALLE – Zutritt ab 4 Jahren"
        audienceOf("pfefferbergtheater-maerchen-school.html") shouldBe "Schulvorstellung ab 4 Jahren"
        audienceOf("pfefferbergtheater-maerchen-adult.html") shouldBe null
        production.childrensAudience shouldBe null
    }

    @Test
    fun `leaves an adults-only show for twelve-year-olds unmarked`() {
        audienceOfPage("""<main><div class="richtext"><p><em>Nur für Erwachsene – Zutritt ab 12 Jahren</em></p></div></main>""") shouldBe null
    }

    @Test
    fun `reads the image and the ticket link`() {
        production.imageUrl shouldBe "https://pfefferberg-theater.de/site/assets/files/29934/fil.800x600n.webp"
        production.ticketUrl.shouldNotBeNull() shouldStartWith "https://pfefferberg.billeto.net/"
    }

    private fun guest(fixture: String) = PfefferbergTheaterProductionPageScraper().scrape(fixtureDocument("pfefferbergtheater/$fixture", url))

    // A guest company sells in its own shop and shows no billeto button (#7325).
    @Test
    fun `takes a guest show's ticket link from the JSON-LD offer`() {
        guest("pfefferbergtheater-guest-kuschel-comedy.html").ticketUrl shouldBe "https://standup-republic.de/landing/kuschel-comedy"
        guest("pfefferbergtheater-guest-comedy-slam.html").ticketUrl shouldBe
            "https://kiezpoeten.com/poetryslam-reihen/pfefferberg-comedy-concert/"
    }

    // This page's JSON-LD carries a raw line break in its description, so it does not parse.
    @Test
    fun `reads the offer link from a JSON-LD block that does not parse`() {
        guest("pfefferbergtheater-guest-poetry-slam.html").ticketUrl shouldBe
            "https://t.rausgegangen.de/tickets/die-jolly-wholesome-poetry-slam-weihnachts-revue"
    }

    @Test
    fun `never takes the house's own site as the ticket link`() {
        val page =
            """<main><div class="richtext"><p>Text</p></div></main><script type="application/ld+json">
            {"@type": "TheaterEvent", "name": "X", "offers": {"@type": "Offer", "url": "https://www.pfefferberg-theater.de"},
             "organizer": {"@type": "Organization", "url": "https://www.pfefferberg-theater.de"}}</script>"""
        PfefferbergTheaterProductionPageScraper().scrape(Jsoup.parse(page, url)).ticketUrl shouldBe null
    }

    @Test
    fun `reads a guest show's flat door price, and none on the house's own pages`() {
        guest("pfefferbergtheater-guest-poetry-slam.html").priceBoxOffice shouldBe BigDecimal("25")
        guest("pfefferbergtheater-guest-comedy-slam.html").priceBoxOffice shouldBe BigDecimal("25")
        guest("pfefferbergtheater-guest-kuschel-comedy.html").priceBoxOffice shouldBe null
        PRODUCTION_PAGES.forEach { guest(it).priceBoxOffice shouldBe null }
    }

    private companion object {
        val PRODUCTION_PAGES =
            listOf(
                "pfefferbergtheater-production.html",
                "pfefferbergtheater-maerchen-adult.html",
                "pfefferbergtheater-maerchen-family.html",
                "pfefferbergtheater-maerchen-school.html"
            )
    }
}
