package de.norm.events.scraper.so36

import de.norm.events.event.ArtistRole
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test

/** What [So36DetailPageScraper] leaves out of a concert's acts: a starred extra-date note, a festival bracket, a joint set's `mit`. */
class So36BillingTailTest {
    private val scraper = So36DetailPageScraper()
    private val url = "https://www.so36.com/produkte/1-tickets-x-so36-berlin-am-07-01-2027"

    private fun acts(
        title: String,
        subtitle: String
    ) = scraper
        .scrape(
            Jsoup.parse(
                """
                <h1><span itemprop="name">$title</span><small class="subtitle">$subtitle</small></h1>
                <small class="supertitle">Konzert</small>
                <div class="product_description"><p>Ein Abend im SO36.</p></div>
                """.trimIndent(),
                url
            ),
            url
        ).shouldNotBeNull()
        .artists
        .map { Triple(it.name, it.role, it.featuredWithPrevious) }

    @Test
    fun `drops a starred extra-date note and bills a joint set's second act as the first one's guest`() {
        // Event 20057: the headliner was `Die Verlierer *Zusatzshow`, and the joint set one act.
        acts("DIE VERLIERER *ZUSATZSHOW*", "+ Special Guests :Jeff Clarke und Gina D'Orio mit Chris Imler") shouldBe
            listOf(
                Triple("DIE VERLIERER", ArtistRole.HEADLINER, false),
                Triple("Jeff Clarke", ArtistRole.SUPPORT, false),
                Triple("Gina D'Orio", ArtistRole.SUPPORT, false),
                Triple("Chris Imler", ArtistRole.GUEST, true)
            )
    }

    @Test
    fun `keeps an act's own backing after mit as one act`() {
        // The persistence boundary strips the backing ([de.norm.events.scraper.stripArtistSuffix]); here it must not become a guest.
        acts("HEADLINER", "+ Support: Lea Sommer mit Band").map { it.first } shouldBe listOf("HEADLINER", "Lea Sommer mit Band")
    }

    @Test
    fun `bills the act before a bracket that names its festival`() {
        // Event 20058 billed nobody.
        acts("24/7 DIVA HEAVEN (DIVA FEST)", "SELF/TITLED TOUR 2027") shouldBe
            listOf(Triple("24/7 DIVA HEAVEN", ArtistRole.HEADLINER, false))
    }
}
