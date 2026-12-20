package de.norm.events.scraper.schokoladen

import de.norm.events.event.EventType
import io.kotest.assertions.assertSoftly
import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test

/** The extra type `PARTY` of a concert that goes on with DJs (#6982). The wordings are the venue's, read on 2026-12-20. */
class SchokoladenAftershowPartyTest {
    private val scraper = SchokoladenOverviewPageScraper()
    private val baseUrl = "https://www.schokoladen-mitte.de/"

    private fun extraTypes(
        subtitle: String = "",
        description: String = "",
        category: String = "Musik"
    ): Set<EventType> =
        scraper
            .scrape(
                Jsoup.parse(
                    """
                    <div class="event"><h6 class="category">$category</h6><h2 class="fw-bold">Some Band (punk, bln)</h2>
                      <h6 class="subtitle">$subtitle</h6>
                      <div class="event-info" id="e20270116" data-event-date="2027-01-16"><div class="event-description">$description</div></div></div>
                    """.trimIndent(),
                    baseUrl
                ),
                baseUrl
            ).single()
            .extraEventTypes

    @Test
    fun `a subtitle that names a DJ after the show makes the concert a party too`() {
        assertSoftly {
            listOf(
                "&amp; after 22h: DJ Mietze Fiebels (post-punk / new wave)",
                "&amp; after 22h: Contravolta DJ-Team (indie / 60-80s pop-shreds / underground &amp; hits)",
                "&amp; after 22h: ship Those Hakes w/ DJ Heller than Hell (psych world disco)",
                "&amp; after 22h: Everything Crash DJ-Set (ska, rocksteady)",
                "&amp; after 22h: fragil/stabil DJ night (indie-rock, post-punk, new wave, ...)",
                // The line-up bills nobody from this one: the words before "DJs" name the night.
                "&amp; after 22h: No Tears For The Creatures Of The Night DJs (punk)",
                "&amp; nach 22 uhr: DJs SPU Mandy &amp; Randy &amp; Deejay Sassi +1",
                "&amp; after midnight DJs Whywolf &amp; Cool Cat Tommy T (disco, dance-punk, house ...)",
                "+ aftershow bar-dj-set w/ crunch tapes very own Covvboy",
                "+ DJ Calamidades Lola"
            ).forEach { withClue(it) { extraTypes(subtitle = it) shouldBe setOf(EventType.PARTY) } }
        }
    }

    @Test
    fun `a description that names a DJ after the concert makes it a party too`() {
        assertSoftly {
            listOf(
                "<p>A bio.</p><p>and after the concert:</p><p>- Contravolta DJ-Team -</p><p>indie / 60-80s</p>",
                "<p>A bio.<br><strong>and after the concert:</strong><br><br>- Ship Those Hakes w/ DJ Heller Than Hell -<br>disco</p>",
                "<p>and after the concert: DJ Mietze Fiebels</p>",
                "<p>Aftershow DJ's, Suzy Creamcheese (60's) &amp; Smoke Turner (60's)</p>",
                "<p>Aftershow DJ set by Covvboy, founder of the label Crunch Tapes.</p>"
            ).forEach { withClue(it) { extraTypes(description = it) shouldBe setOf(EventType.PARTY) } }
        }
    }

    @Test
    fun `the same wording without a DJ adds nothing`() {
        assertSoftly {
            listOf("&amp; after 22h: Kneipenabend / Bar Night", "&amp; after 22h: DJ TBA", "+ aftershow drinks", "").forEach {
                withClue(it) { extraTypes(subtitle = it) shouldBe emptySet() }
            }
            listOf(
                "<p>and after the concert:</p><p>- the bar stays open -</p><p>DJ Sol Tight plays here next week.</p>",
                "<p>and after the concert:</p>",
                // A DJ with no word about the time after the show, as in a band's bio.
                "<p>Nebenbei Northern Soul-DJ, formierte er die Band.</p>",
                "<p>After 10 years as a DJ she started the band.</p>",
                "<p>nach 20 Jahren: the DJ returns</p>"
            ).forEach { withClue(it) { extraTypes(description = it) shouldBe emptySet() } }
        }
    }

    @Test
    fun `a night that is no concert keeps no extra type`() {
        assertSoftly {
            listOf("Spezial", "Party", "Lesung").forEach {
                withClue(it) { extraTypes(subtitle = "&amp; after 22h: DJ Anita Drink (gay / glam)", category = it) shouldBe emptySet() }
            }
        }
    }
}
