package de.norm.events.scraper.so36

import de.norm.events.event.ArtistRole
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

/** A benefit night [So36DetailPageScraper] bills by the acts of its subtitle, not by its name (#6216). */
class So36BenefitNightTest {
    private val scraper = So36DetailPageScraper()

    // Event 11759, "CHOIRS FOR KÄLTEHILFE", 9 December 2026.
    private val url = "https://www.so36.com/produkte/102659-tickets-choirs-for-kaeltehilfe-so36-berlin-am-09-12-2026"

    @Test
    fun `bills the acts of a plus-joined subtitle when the title names a benefit night`() {
        val event = scraper.scrape(fixtureDocument("so36/so36-detail-benefit-choirs.html", url), url)!!

        event.artists.map { it.name to it.role } shouldBe
            listOf("ok!choir" to ArtistRole.HEADLINER, "Dienstag Choir" to ArtistRole.HEADLINER, "BVG Choir" to ArtistRole.HEADLINER)
        event.promoters shouldBe listOf("ok!choir n.e.V.")
    }

    @Test
    fun `reads a plus-joined subtitle only when the title bills nobody and it names two acts`() {
        fun acts(
            title: String,
            subtitle: String
        ): List<String> {
            val document = fixtureDocument("so36/so36-detail-benefit-choirs.html", url)
            document.selectFirst("h1 [itemprop=name]")!!.text(title)
            document.selectFirst("small.subtitle")!!.text(subtitle)
            return scraper.scrape(document, url)!!.artists.map { it.name }
        }

        acts("BVG CHOIR", "ok!choir + Dienstag Choir") shouldBe listOf("BVG CHOIR")
        acts("CHOIRS FOR KÄLTEHILFE", "mit dem ok!choir") shouldBe emptyList()
        acts("CHOIRS FOR KÄLTEHILFE", "ok!choir + TBA") shouldBe listOf("ok!choir")
        acts("CHOIRS FOR KÄLTEHILFE", "+ ok!choir + Dienstag Choir") shouldBe listOf("ok!choir", "Dienstag Choir")
    }
}
