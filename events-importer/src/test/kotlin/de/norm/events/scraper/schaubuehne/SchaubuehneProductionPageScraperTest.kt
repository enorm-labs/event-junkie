package de.norm.events.scraper.schaubuehne

import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.kotest.matchers.string.shouldStartWith
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test

class SchaubuehneProductionPageScraperTest {
    private val scraper = SchaubuehneProductionPageScraper()
    private val page = "https://www.schaubuehne.de/de/produktionen/stereophonic.html"
    private val document by lazy { fixtureDocument("schaubuehne/schaubuehne-stereophonic.html", page) }

    @Test
    fun `reads the production's own text and image, not its credits`() {
        val production = scraper.scrape(document).shouldNotBeNull()

        val description = production.description.shouldNotBeNull()
        description shouldStartWith "Ein Tonstudio in Kalifornien in den Siebzigerjahren."
        description shouldContain "der Band Arcade Fire, komponiert."
        description shouldNotContain "Regie:"
        production.imageUrl shouldBe "https://www.schaubuehne.de/uploads/Stereophonic/STEREOPHONIC_3-7510.jpg"
    }

    @Test
    fun `reads a text whose later paragraphs sit in pasted divs`() {
        val page = "https://www.schaubuehne.de/de/produktionen/der-geizige.html"
        val description = scraper.description(fixtureDocument("schaubuehne/schaubuehne-der-geizige.html", page)).shouldNotBeNull()

        description shouldStartWith "Der geizige Harpagon ist seit vielen Jahren verwitwet"
        description shouldContain "spielt die Titelrolle."
        description shouldNotContain "Bühne:"
    }

    @Test
    fun `finds the English page through the language switch`() {
        scraper.englishPage(document) shouldBe "https://www.schaubuehne.de/en/productions/stereophonic.html"

        val english = fixtureDocument("schaubuehne/schaubuehne-stereophonic-en.html", "https://www.schaubuehne.de/en/productions/stereophonic.html")
        scraper.description(english).shouldNotBeNull() shouldStartWith "A recording studio in California, the 1970s."
    }

    @Test
    fun `reads no image from an empty og image, and still counts the page as read (event 21114)`() {
        // The base makes Jsoup resolve the empty value to `https://www.schaubuehne.de/de/` (#7838).
        val html =
            """
            <html><head><base href="https://www.schaubuehne.de/de/" /><meta property="og:image" content=""/></head>
            <body><h1>Das blinde Licht</h1></body></html>
            """.trimIndent()

        val production = scraper.scrape(Jsoup.parse(html, "https://www.schaubuehne.de/de/produktionen/das-blinde-licht.html")).shouldNotBeNull()

        production.imageUrl.shouldBeNull()
        production.description.shouldBeNull()
    }

    @Test
    fun `yields nothing for a page without a heading`() {
        scraper.scrape(Jsoup.parse("<html><body></body></html>", page)).shouldBeNull()
    }

    @Test
    fun `reads a talk's page`() {
        val talk =
            fixtureDocument(
                "schaubuehne/schaubuehne-streit-ums-politische.html",
                "https://www.schaubuehne.de/de/produktionen/streit-ums-politische-die-gekraenkte-gesellschaft.html"
            )

        scraper
            .scrape(talk)
            .shouldNotBeNull()
            .description
            .shouldNotBeNull()
    }
}
