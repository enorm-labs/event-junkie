package de.norm.events.scraper.lido

import de.norm.events.event.ArtistRole
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.UNRESOLVED_EVENT_DATE
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalTime

/**
 * Unit tests for [LidoDetailPageScraper].
 *
 * Uses a static HTML fixture derived from a real Lido detail page for
 * deterministic, offline-safe testing without HTTP fetching.
 */
class LidoDetailPageScraperTest {
    private val scraper = LidoDetailPageScraper()
    private val sourceUrl = "https://www.lido-berlin.de/events/2026-06-15-sorry"

    private val sorry: ScrapedEvent by lazy { scraper.scrape(fixtureDocument("lido/lido-detail-sorry.html", sourceUrl), sourceUrl)!! }

    @Test
    fun `parses title, type and times from the shared event header`() {
        sorry.title shouldBe "SORRY"
        sorry.eventType shouldBe "CONCERT"
        sorry.doorsTime shouldBe LocalTime.of(19, 0)
        sorry.startTime shouldBe LocalTime.of(20, 0)
    }

    @Test
    fun `derives sourceId from the URL slug`() {
        sorry.sourceId shouldBe "lido:2026-06-15-sorry"
    }

    @Test
    fun `leaves the date to the overview because the detail header carries none`() {
        sorry.eventDate shouldBe UNRESOLVED_EVENT_DATE
    }

    @Test
    fun `parses the presenter as a promoter`() {
        sorry.promoters shouldContainExactly listOf("Puschen")
    }

    @Test
    fun `splits presale and box-office prices, tolerating the non-breaking space before the euro sign`() {
        // "25,00 €" Vorverkauf → presale; "30,00 €" Abendkasse → box office.
        sorry.pricePresale shouldBe BigDecimal("25.00")
        sorry.priceBoxOffice shouldBe BigDecimal("30.00")
    }

    @Test
    fun `stores the general presale, not the under-25 concession before it, and keeps both tiers as the note`() {
        val url = "https://www.lido-berlin.de/events/2026-12-01-x"
        val html =
            """
            <html><body><div class="event-ticket__content__title"><a href="/events/2026-12-01-x">X</a></div>
            <div class="event-purchase__prices">
            <div class="price"><div class="price__value">27,00&nbsp;€</div><div class="price__label">U25</div></div>
            <div class="price"><div class="price__value">32,00&nbsp;€</div><div class="price__label">Vorverkauf <div class="price__hint">+ Geb</div></div></div>
            </div></body></html>
            """.trimIndent()
        val event = scraper.scrape(Jsoup.parse(html, url), url)!!

        event.pricePresale shouldBe BigDecimal("32.00")
        event.priceBoxOffice.shouldBeNull()
        event.priceNote shouldBe "U25: 27,00 € · Vorverkauf + Geb: 32,00 €"
    }

    @Test
    fun `writes no price note when no tier is a concession`() {
        sorry.priceNote.shouldBeNull()
    }

    @Test
    fun `parses the ticket shop URL and image`() {
        sorry.ticketUrl shouldContain "tixforgigs.com"
        sorry.imageUrl shouldContain "kulturhaeuser-production"
    }

    @Test
    fun `parses the artist biography into the description`() {
        sorry.description.shouldNotBeNull()
        sorry.description!! shouldContain "Who are Sorry"
    }

    // The merge takes these only for a teaser entry, which has no subtitle of its own (#6022).
    @Test
    fun `keeps a br in a paragraph as a line break, and drops a rule of underscores (event 17152)`() {
        val url = "https://www.lido-berlin.de/events/2027-04-30-x"
        val html =
            """
            <html><body><div class="event-ticket__content__title"><a href="/events/2027-04-30-x">X</a></div>
            <div class="event-description__text"><p>Die Party!</p>
            <p>________________________________<br>Rap Über Hass - Party<br>________________________________<br>Hinweise:<br>Eintritt 18+</p></div>
            </body></html>
            """.trimIndent()

        scraper.scrape(Jsoup.parse(html, url), url)!!.description shouldBe "Die Party!\n\nRap Über Hass - Party\nHinweise:\nEintritt 18+"
    }

    @Test
    fun `reads the acts from the header as the overview reads an article`() {
        sorry.artists shouldContainExactly
            listOf(
                ScrapedArtist("SORRY", ArtistRole.HEADLINER, titleDerived = true),
                ScrapedArtist("SNAKE ORANGE CAKE", ArtistRole.SUPPORT)
            )
    }

    @Test
    fun `returns null when the page has no event content`() {
        val doc = Jsoup.parse("<html><body><main></main></body></html>", sourceUrl)
        scraper.scrape(doc, sourceUrl).shouldBeNull()
    }

    @Test
    fun `keeps the shouted banner under the subtitle as the status note, which names where the show moved`() {
        val url = "https://www.lido-berlin.de/events/2026-11-10-sons-of-legion"
        val sonsOfLegion = scraper.scrape(fixtureDocument("lido/lido-detail-relocated.html", url), url)!!

        sonsOfLegion.status shouldBe "RELOCATED"
        sonsOfLegion.subtitle shouldBe "„Soul to SØL World Tour 2026\""
        sonsOfLegion.statusNote shouldBe "HOCHVERLEGT IN DAS COLUMBIA THEATER. BEREITS GEKAUFTE TICKETS BEHALTEN IHRE GÜLTIGKEIT!"
        sonsOfLegion.toEventEntity(venueId = 1, venueSlug = "lido", eventSourceId = 1).relocatedTo shouldBe "Columbia Theater"
    }

    // The 2027-09-30 event page, read 2026-12-05: the header carries the article's title and subtitle (#6031).
    @Test
    fun `bills the acts of a Live line from the header as from the article`() {
        val url = "https://www.lido-berlin.de/events/2027-09-30-new-waves-day-club-edition"
        val html =
            """
            <html><body><main><header class="event-ticket">
              <div class="event-ticket__content__title"><a href="/events/2027-09-30-new-waves-day-club-edition">NEW WAVES DAY CLUB EDITION</a></div>
              <div class="event-ticket__content__subtitle">Live: MOUTH ULCERS + THEN COMES SILENCE + THE DEPTHS</div>
              <div class="event-ticket__type"><div class="event-ticket__type__label">Concert</div></div>
            </header></main></body></html>
            """.trimIndent()

        scraper.scrape(Jsoup.parse(html, url), url)!!.artists shouldContainExactly
            listOf(
                ScrapedArtist("MOUTH ULCERS", ArtistRole.HEADLINER),
                ScrapedArtist("THEN COMES SILENCE", ArtistRole.HEADLINER),
                ScrapedArtist("THE DEPTHS", ArtistRole.HEADLINER)
            )
    }
}
