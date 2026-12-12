package de.norm.events.scraper.so36

import de.norm.events.event.ArtistRole
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test

/** An anniversary title [So36DetailPageScraper] bills by the band it names, when the description names the band too. */
class So36AnniversaryTitleTest {
    private val scraper = So36DetailPageScraper()

    @Test
    fun `bills the band an anniversary title names, when the description names it on its own`() {
        // Event 17646: `30 JAHRE TIEFENRAUSCH` billed only its two support acts.
        fun acts(
            title: String,
            prose: String
        ) = scraper
            .scrape(
                Jsoup.parse(
                    """
                    <h1><span itemprop="name">$title</span><small class="subtitle">+ The Garlic We Crush + Especias en Extinción</small></h1>
                    <small class="supertitle">Konzert</small>
                    <div class="product_description"><p>$prose</p></div>
                    """.trimIndent(),
                    "https://www.so36.com/produkte/1-tickets-x-so36-berlin-am-03-04-2027"
                ),
                "https://www.so36.com/produkte/1-tickets-x-so36-berlin-am-03-04-2027"
            ).shouldNotBeNull()
            .artists
            .map { it.name to it.role }

        acts("30 JAHRE TIEFENRAUSCH", "30 Jahre Tiefenrausch! 1997 gegründet, prägten Tiefenrausch die Berliner Ska-Punk-Szene.") shouldBe
            listOf(
                "TIEFENRAUSCH" to ArtistRole.HEADLINER,
                "The Garlic We Crush" to ArtistRole.SUPPORT,
                "Especias en Extinción" to ArtistRole.SUPPORT
            )
        acts("20 JAHRE SO36 PUNK", "Wir feiern.").map { it.first } shouldBe listOf("The Garlic We Crush", "Especias en Extinción")
        acts("25 JAHRE SO36", "25 Jahre SO36, und das SO36 feiert.").map { it.first } shouldBe listOf("The Garlic We Crush", "Especias en Extinción")
    }
}
