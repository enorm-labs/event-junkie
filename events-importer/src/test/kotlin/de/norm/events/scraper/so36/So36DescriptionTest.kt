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

    @Test
    fun `keeps a list written one name to a paragraph under its label as one paragraph`() {
        // Event 22299: each act is a <p> of its own under `Performers & Dancers :` and `Music :`.
        val url = "https://www.so36.com/produkte/100654-tickets-deniz-tekin-soft-analog-so36-berlin-am-21-03-2027"
        val document = fixtureDocument("so36/so36-detail-comma-bill.html", url)
        document.selectFirst(".product_description")!!.html(HOOCHIE_KOO)

        scraper.scrape(document, url)!!.description shouldBe
            "HOOCHIE KOO\n\nEarly Bird til 13.01.\n\nPerformers & Dancers :\nCadbury Parfait (GB)\nEvilyn Frantic\n\n" +
            "Music :\nBella & The Bizarre\nDJ Don Rogall & the Hoochie Krew\nfeat. Rasp Thorne\nBoris Blade\n" +
            "special guests: Anita Drink & more\n\nHoochie Koo is a party like no other."
    }
}

internal const val HOOCHIE_KOO =
    "<p><strong>HOOCHIE KOO&nbsp;</strong></p><p>Early Bird til 13.01.</p><p>&nbsp;</p><p><strong>Performers &amp; Dancers :&nbsp;</strong></p><p>Cadbury Parfait (GB)</p><p>Evilyn Frantic</p><p>&nbsp;</p><p><strong>Music :&nbsp;</strong></p><p>Bella &amp; The Bizarre</p><p>DJ Don Rogall &amp; the Hoochie Krew</p><p>feat. Rasp Thorne</p><p>Boris Blade&nbsp;</p><p>special guests: Anita Drink &amp; more</p><p>&nbsp;</p><p>Hoochie Koo is a party like no other.</p>"
