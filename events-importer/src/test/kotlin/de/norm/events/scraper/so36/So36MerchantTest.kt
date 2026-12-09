package de.norm.events.scraper.so36

import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test

/** The `Anbieter/Veranstalter` merchant [So36DetailPageScraper] drops when it is the billed act's own company. */
class So36MerchantTest {
    private val scraper = So36DetailPageScraper()
    private val url = "https://www.so36.com/produkte/104514-tickets-paves-16-so36-berlin-am-24-10-2027"

    private fun concert(
        title: String,
        merchant: String
    ) = scraper
        .scrape(
            Jsoup.parse(
                """
                <html><body>
                  <small class="supertitle">Konzert</small>
                  <h1><span itemprop="name">$title</span><small class="subtitle">RELOAD TOUR</small></h1>
                  <div class="product_merchant"><b>$merchant</b></div>
                </body></html>
                """.trimIndent(),
                url
            ),
            url
        ).shouldNotBeNull()

    @Test
    fun `drops the act's own company and keeps the act`() {
        // #6212: `PAVES 16`, sold by `Paves 16 GmbH`.
        concert("PAVES 16", "Paves 16 GmbH").let {
            it.promoters shouldHaveSize 0
            it.artists.map { a -> a.name } shouldBe listOf("PAVES 16")
        }
        concert("PAVES 16", "Paves 16 e. V.").promoters shouldHaveSize 0
    }

    @Test
    fun `keeps a label named after the act`() {
        concert("PAVES 16", "Paves 16 Music").promoters shouldBe listOf("Paves 16 Music")
        concert("PAVES 16", "Paves 16 Music GmbH").promoters shouldBe listOf("Paves 16 Music GmbH")
    }
}
