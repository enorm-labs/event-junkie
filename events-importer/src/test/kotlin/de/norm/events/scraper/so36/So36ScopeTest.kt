package de.norm.events.scraper.so36

import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.shouldBe
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test

/** [So36DetailPageScraper.isOutOfScope]: a night at another house (#5702) and a market (#5874) drop their event. */
class So36ScopeTest {
    private val scraper = So36DetailPageScraper()

    private val concertUrl =
        "https://www.so36.com/produkte/95201-tickets-poison-ruin-so36-berlin-am-09-07-2026"
    private val partyUrl =
        "https://www.so36.com/produkte/97683-tickets-last-night-so36-berlin-am-03-07-2026"

    @Test
    fun `puts a ticket SO36 sells for another house out of scope, by the JSON-LD location`() {
        val url = "https://www.so36.com/produkte/98300-tickets-bloody-hawk-gleis9-bochum-am-29-11-2026"
        scraper.isOutOfScope(fixtureDocument("so36/so36-detail-other-house.html", url)) shouldBe true
    }

    @Test
    fun `puts a market out of scope, by its title`() {
        // Event 13791: the house's own night at SO36, with DJs in the background.
        val url = "https://www.so36.com/produkte/103291-tickets-nachtflohmarkt-so36-berlin-am-16-12-2026"
        scraper.isOutOfScope(fixtureDocument("so36/so36-detail-nachtflohmarkt.html", url)) shouldBe true

        fun titled(title: String) =
            fixtureDocument("so36/so36-detail-concert.html", concertUrl).apply {
                selectFirst("h1 [itemprop=name]")!!.text(title)
            }
        scraper.isOutOfScope(titled("XMAS DESIGN MARKET")) shouldBe true
        scraper.isOutOfScope(titled("MARKTSCHREIER")) shouldBe false
        scraper.isOutOfScope(titled("SUPERMARKET SWEEP")) shouldBe false
    }

    @Test
    fun `keeps a night whose JSON-LD location is SO36, or that names no location, in scope`() {
        scraper.isOutOfScope(fixtureDocument("so36/so36-detail-ampersand.html", concertUrl)) shouldBe false
        // The concert and party fixtures carry a JSON-LD event without a location.
        scraper.isOutOfScope(fixtureDocument("so36/so36-detail-concert.html", concertUrl)) shouldBe false
        scraper.isOutOfScope(fixtureDocument("so36/so36-detail-party.html", partyUrl)) shouldBe false
        scraper.isOutOfScope(Jsoup.parse("<html><body><h1><span itemprop=name>X</span></h1></body></html>", concertUrl)) shouldBe false
    }

    @Test
    fun `ignores case and whitespace in the location name`() {
        fun page(location: String) =
            Jsoup.parse(
                """<html><head><script type="application/ld+json">""" +
                    """{"@type":"Event","name":"X","location":{"@type":"Place","name":"$location"}}</script></head><body></body></html>""",
                concertUrl
            )
        scraper.isOutOfScope(page(" So 36 ")) shouldBe false
        scraper.isOutOfScope(page("so36")) shouldBe false
        scraper.isOutOfScope(page("Hole44")) shouldBe true
    }
}
