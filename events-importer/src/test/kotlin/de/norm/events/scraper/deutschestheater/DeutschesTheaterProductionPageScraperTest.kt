package de.norm.events.scraper.deutschestheater

import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldEndWith
import io.kotest.matchers.string.shouldNotContain
import io.kotest.matchers.string.shouldStartWith
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test

class DeutschesTheaterProductionPageScraperTest {
    private val scraper = DeutschesTheaterProductionPageScraper()

    private fun production(file: String) =
        scraper.scrape(fixtureDocument("deutschestheater/$file", "https://www.deutschestheater.de/programm/produktionen/x")).shouldNotBeNull()

    @Test
    fun `reads the text and the header image, without the theme tags and the running time`() {
        val production = production("deutschestheater-spirit-and-the-dust.html")

        val description = production.description.shouldNotBeNull()
        description shouldStartWith "Hope Foster ist erfolgreiche Immobilienmaklerin."
        description shouldEndWith "Uraufführung von Noah Haidle."
        description shouldNotContain "Wahlfamilie"
        description shouldNotContain "2 Stunden"
        production.imageUrl shouldBe
            "https://www.deutschestheater.de/fileadmin/_processed_/e/9/csm_web__Spirit-and-the-Dust_c_Eike_Walkenhorst_1589fb6549.jpg"
    }

    @Test
    fun `takes the still of a header that plays a video`() {
        val page =
            Jsoup.parse(
                """<section class="module-header--with-image"><video poster="/fileadmin/still.png"></video></section>""",
                "https://www.deutschestheater.de/programm/produktionen/immortal"
            )

        scraper.scrape(page)?.imageUrl shouldBe "https://www.deutschestheater.de/fileadmin/still.png"
    }

    @Test
    fun `reads a talk's page that shows no picture`() {
        val talk = production("deutschestheater-rosa-luxemburg.html")

        talk.description.shouldNotBeNull() shouldStartWith "Die bürgerliche Demokratie"
        talk.imageUrl.shouldBeNull()
    }

    @Test
    fun `returns null for a page without text or image`() {
        scraper.scrape(Jsoup.parse("<main><p>nothing</p></main>")).shouldBeNull()
    }
}
