package de.norm.events.scraper.so36

import de.norm.events.event.EventType
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

/** The type [So36DetailPageScraper] gives a page SO36 files under `Event`, the category that maps to no type (#6230). */
class So36AssemblyTypeTest {
    private val scraper = So36DetailPageScraper()
    private val url = "https://www.so36.com/produkte/95201-tickets-poison-ruin-so36-berlin-am-09-07-2026"

    private fun typeAndActs(
        title: String,
        subtitle: String
    ): Pair<String?, List<String>> {
        val document = fixtureDocument("so36/so36-detail-concert.html", url)
        document.selectFirst("small.supertitle:not(.ticketsfor)")!!.text("Event")
        document.selectFirst("h1 [itemprop=name]")!!.text(title)
        document.selectFirst("small.subtitle")!!.text(subtitle)
        val event = scraper.scrape(document, url)!!
        return event.eventType to event.artists.map { it.name }
    }

    @Test
    fun `types an assembly as other and bills no act for it`() {
        // Event 17356.
        typeAndActs("KIEZVERSAMMLUNG KREUZBERG 2027", "Bündnis Zwangsräumung verhindern") shouldBe (EventType.OTHER.name to emptyList())
        typeAndActs("Mieterversammlung", "Offenes Treffen").first shouldBe EventType.OTHER.name
        typeAndActs("VOLLVERSAMMLUNG", "Offenes Treffen").first shouldBe EventType.OTHER.name
        typeAndActs("Plenum", "Offenes Treffen").first shouldBe EventType.OTHER.name
    }

    @Test
    fun `types a concert filed under Event still as a concert`() {
        typeAndActs("POISON RUIN", "Live") shouldBe (EventType.CONCERT.name to listOf("POISON RUIN"))
    }
}
