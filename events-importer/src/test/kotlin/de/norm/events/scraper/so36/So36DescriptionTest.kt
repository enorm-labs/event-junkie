package de.norm.events.scraper.so36

import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

/** The description [So36DetailPageScraper] reads from `.product_description`. */
class So36DescriptionTest {
    private val scraper = So36DetailPageScraper()

    @Test
    fun `reads a double line break inside one paragraph as a paragraph break`() {
        // Event 11759: the whole text is one <p>, its paragraphs split by <br><br>.
        val url = "https://www.so36.com/produkte/100654-tickets-deniz-tekin-soft-analog-so36-berlin-am-21-03-2027"
        val document = fixtureDocument("so36/so36-detail-comma-bill.html", url)
        document
            .selectFirst(
                ".product_description"
            )!!
            .html("<p>Let´s do it again Berlin!<br><br>Der gesamte Erlös geht an die Kältehilfe.<br><br>Kommt vorbei!</p>")

        scraper.scrape(document, url)!!.description shouldBe "Let´s do it again Berlin!\n\nDer gesamte Erlös geht an die Kältehilfe.\n\nKommt vorbei!"
    }

    @Test
    fun `reads a double line break with style attributes as a paragraph break`() {
        // Event 11759 on the live page: the editor writes every <br> with its own attributes.
        val url = "https://www.so36.com/produkte/100654-tickets-deniz-tekin-soft-analog-so36-berlin-am-21-03-2027"
        val document = fixtureDocument("so36/so36-detail-comma-bill.html", url)
        val br = """<br fr-original-style="" style="box-sizing: border-box;">"""
        document
            .selectFirst(".product_description")!!
            .html("<p>Let´s do it again Berlin!$br${br}Der gesamte Erlös geht an die Kältehilfe.${br}Eintritt frei.$br${br}Kommt vorbei!</p>")

        scraper.scrape(document, url)!!.description shouldBe
            "Let´s do it again Berlin!\n\nDer gesamte Erlös geht an die Kältehilfe.\nEintritt frei.\n\nKommt vorbei!"
    }
}
