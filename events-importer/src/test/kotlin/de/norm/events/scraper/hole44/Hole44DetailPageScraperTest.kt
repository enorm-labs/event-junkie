package de.norm.events.scraper.hole44

import de.norm.events.event.ArtistRole
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.fixtureDocument
import de.norm.events.scraper.fixtureText
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldEndWith
import io.kotest.matchers.string.shouldNotContain
import io.kotest.matchers.string.shouldStartWith
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.LocalTime

/**
 * Unit tests for [Hole44DetailPageScraper].
 *
 * Uses real detail-page snapshots: a fully-populated concert (promoter, support,
 * multiple genres, doors, image, JSON-LD description), a relocated show, and a
 * single-genre concert with no support act and an ampersand in its promoter name.
 */
class Hole44DetailPageScraperTest {
    private val scraper = Hole44DetailPageScraper()

    private fun parse(
        fixture: String,
        url: String
    ): ScrapedEvent? = scraper.scrape(fixtureDocument("hole44/$fixture", url), url)

    @Test
    fun `parses all detail fields for a fully populated concert`() {
        val url = "https://hole-berlin.de/event/2026-08-02-municipal-waste/"
        val event = parse("hole44-detail-standard.html", url).shouldNotBeNull()

        event.title shouldBe "Municipal Waste"
        event.eventType shouldBe "CONCERT"
        event.eventDate shouldBe LocalDate.of(2026, 8, 2)
        event.startTime shouldBe LocalTime.of(20, 0)
        event.doorsTime shouldBe LocalTime.of(19, 0)
        event.genre shouldBe "crossover trash, Hardcore-Punk, Trash Metal"
        event.status shouldBe "SCHEDULED"
        event.sourceUrl shouldBe url
        event.sourceId shouldBe "hole44:2026-08-02-municipal-waste"
        // Description and image come from the schema.org Event JSON-LD block.
        event.description.shouldNotBeNull() shouldStartWith "Crossover Thrash Metal"
        event.imageUrl shouldBe "https://hole-berlin.de/wp-content/uploads/2026/02/municipal-waste-berlin.webp"
        event.promoters shouldContainExactly listOf("Trinity Music")
        event.artists shouldContainExactly
            listOf(
                ScrapedArtist("Municipal Waste", ArtistRole.HEADLINER, titleDerived = true),
                ScrapedArtist("Battlecreek", ArtistRole.SUPPORT)
            )
    }

    @Test
    fun `reads the relocation status from the detail header`() {
        val url = "https://hole-berlin.de/event/2026-11-20-luke-combs-uk-tribute/"
        val event = parse("hole44-detail-relocated.html", url).shouldNotBeNull()

        event.status shouldBe "RELOCATED"
        event.promoters shouldContainExactly listOf("FKP Scorpio")
        event.genre shouldBe "Country"
    }

    @Test
    fun `strips the presents credit and keeps an ampersand in the promoter name`() {
        val url = "https://hole-berlin.de/event/2026-07-27-kang-yuchan/"
        val event = parse("hole44-detail-simple.html", url).shouldNotBeNull()

        // "Weird World Booking & Promotion GmbH presents" → the trailing credit is stripped.
        event.promoters shouldContainExactly listOf("Weird World Booking & Promotion GmbH")
        event.doorsTime shouldBe LocalTime.of(18, 0)
        event.startTime shouldBe LocalTime.of(19, 0)
        event.artists shouldContainExactly listOf(ScrapedArtist("KANG YUCHAN", ArtistRole.HEADLINER, titleDerived = true))
        event.artists.filter { it.role == ArtistRole.SUPPORT }.shouldBeEmpty()
    }

    @Test
    fun `keeps a promoter whose own name ends in Presents whole`() {
        val url = "https://hole-berlin.de/event/2026-07-27-kang-yuchan/"
        val html =
            fixtureText("hole44/hole44-detail-simple.html")
                .replace("Weird World Booking &amp; Promotion GmbH presents", "AEG Presents")
        val event = scraper.scrape(Jsoup.parse(html, url), url).shouldNotBeNull()

        event.promoters shouldContainExactly listOf("AEG Presents")
    }

    @Test
    fun `reads the ticket shop link from the Tickets button`() {
        // Modern English, 5 September 2026: "Tickets / Eventim" is an `a.button.ticket` anchor (#1140).
        val url = "https://hole-berlin.de/event/2026-09-05-modern-english/"
        val event = parse("hole44-detail-ticket-button.html", url).shouldNotBeNull()

        event.title shouldBe "Modern English"
        event.ticketUrl.shouldNotBeNull() shouldStartWith "https://www.eventim.de/noapp/event/modern-english-hole-44-21500096/"
        event.status shouldBe "RELOCATED"
    }

    @Test
    fun `reads the full description with its paragraphs, not the excerpt of the first JSON-LD block`() {
        // Events 17229 and 17230: an `em-event-schema` block whose description is an excerpt cut with `…` comes first.
        val url = "https://hole-berlin.de/event/2027-06-16-3oh3/"
        val event = parse("hole44-detail-excerpt-schema.html", url).shouldNotBeNull()

        val description = event.description.shouldNotBeNull()
        description shouldStartWith "Es ist fast zwanzig Jahre her, dass 3OH!3"
        description shouldContain "ins Berliner Hole44 führt.\n\n3OH!3 gründeten sich als DIY-Projekt"
        description shouldEndWith "auf ironische Art und Weise respektlos."
        description shouldNotContain "…"
        event.eventDate shouldBe LocalDate.of(2027, 6, 16)
        event.imageUrl shouldBe "https://hole-berlin.de/wp-content/uploads/2026/12/3oh3-berlin.webp"
    }

    @Test
    fun `returns null for a page without an event title`() {
        val url = "https://hole-berlin.de/event/missing/"
        parse2(url) shouldBe null
    }

    private fun parse2(url: String): ScrapedEvent? = scraper.scrape(Jsoup.parse("<html><body></body></html>", url), url)
}
