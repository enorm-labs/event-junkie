package de.norm.events.scraper.gutenberg100

import de.norm.events.event.ArtistRole
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.time.LocalDate

/** Unit tests for [Gutenberg100OverviewPageScraper], against a saved copy of the real home page. */
class Gutenberg100OverviewPageScraperTest {
    private val scraper = Gutenberg100OverviewPageScraper()
    private val baseUrl = "https://www.gutenberg100.de/"

    private val events: List<ScrapedEvent> by lazy {
        scraper.scrape(fixtureDocument("gutenberg100/gutenberg100-overview.html", baseUrl), baseUrl)
    }

    private fun night(date: String) = events.single { it.eventDate == LocalDate.parse(date) }

    private fun flyer(caption: String) =
        scraper.scrape(
            Jsoup.parse(
                """<div class="imageSubtitle"><a class="imagewrapper" href="https://www.gutenberg100.de/s/cc_images/teaserbox_1.png">""" +
                    """<img src="https://www.gutenberg100.de/s/cc_images/cache_1.png"></a><span class="caption">$caption</span></div>""",
                baseUrl
            ),
            baseUrl
        )

    @Test
    fun `scrape reads every dated flyer and skips the undated ones and the closed night`() {
        events shouldHaveSize 20
        events.first().eventDate shouldBe LocalDate.of(2026, 12, 17)
        events.last().eventDate shouldBe LocalDate.of(2027, 1, 30)
        events.none { it.eventDate == LocalDate.of(2027, 1, 1) } shouldBe true
        events.map { it.sourceId }.distinct() shouldHaveSize 20
    }

    @Test
    fun `scrape maps a DJ night with its DJ and flyer`() {
        val event = night("2026-12-18")

        event.title shouldBe "Good-Vibes-only mit DJ Pisi"
        event.eventType shouldBe "PARTY"
        event.startTime.shouldBeNull()
        event.imageUrl shouldBe "https://www.gutenberg100.de/s/cc_images/teaserbox_2488528944.png?t=1794146879"
        event.sourceUrl shouldBe baseUrl
        event.sourceId shouldBe "gutenberg100:2026-12-18"
        event.artists.map { it.name to it.role } shouldContainExactly listOf("DJ Pisi" to ArtistRole.DJ)
    }

    @Test
    fun `a Livemusic night is a concert billed to its band`() {
        val event = night("2027-01-23")

        event.title shouldBe "Doc B Band"
        event.eventType shouldBe "CONCERT"
        event.artists.map { it.name to it.role } shouldContainExactly listOf("Doc B Band" to ArtistRole.HEADLINER)
    }

    @Test
    fun `a karaoke night bills no act, not even its host`() {
        val event = night("2027-01-30")

        event.title shouldBe "Karaoke am Samstag mit Björn"
        event.eventType shouldBe "PARTY"
        event.artists.shouldBeEmpty()
    }

    @Test
    fun `a DJ after mit or closing the name is billed, and a bare name is not`() {
        night("2026-12-25").artists.map { it.name } shouldContainExactly listOf("Laydee Jen")
        night("2026-12-31").artists.map { it.name } shouldContainExactly listOf("DJ JR serious")
        night("2027-01-08").artists.map { it.name } shouldContainExactly listOf("DJ 4 MAT")
        night("2027-01-29").artists.map { it.name } shouldContainExactly listOf("DJ VILLAS")
        night("2027-01-22").artists.shouldBeEmpty()
    }

    @Test
    fun `an impossible date or a caption without a name is skipped`() {
        flyer("31.02.2027 Karaokeparty").shouldBeEmpty()
        flyer("05.02.2027").shouldBeEmpty()
    }

    @Test
    fun `two DJs joined by an ampersand are billed apart`() {
        flyer("05.02.2027 Volles House mit DJ BayZ &amp; DJ VILLAS").single().artists.map { it.name } shouldContainExactly
            listOf("DJ BayZ", "DJ VILLAS")
    }
}
