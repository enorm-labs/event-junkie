package de.norm.events.scraper.labsaal

import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate

/** Unit tests for [LabsaalEventPageScraper], against the cost block of a Modern Events Calendar page. */
class LabsaalEventPageScraperTest {
    private val scraper = LabsaalEventPageScraper()

    private val row =
        ScrapedEvent(
            title = "Night",
            eventDate = LocalDate.of(2026, 11, 29),
            sourceUrl = "https://labsaal.de/events/night/",
            sourceId = "labsaal:night"
        )

    private fun page(cost: String?): Document {
        val block =
            cost
                ?.let {
                    """<div class="mec-event-cost"><i class="mec-sl-wallet"></i><div class="mec-cost">Preise</div>
                      <dl><dd class="mec-events-event-cost">$it</dd></dl></div>"""
                }.orEmpty()
        return Jsoup.parse("""<div class="mec-wrap"><div class="mec-event-meta">$block</div></div>""", row.sourceUrl)
    }

    @Test
    fun `an Eintritt frei line marks the night free and stores no note`() {
        val event = scraper.enrich(row, page("Eintritt frei")).shouldNotBeNull()

        event.free shouldBe true
        event.priceNote.shouldBeNull()
    }

    @Test
    fun `unlabelled tiers are kept as the note, with no presale or box office price`() {
        val event = scraper.enrich(row, page("16,- / 14,- / 10,-")).shouldNotBeNull()

        event.priceNote shouldBe "16,- / 14,- / 10,-"
        event.pricePresale.shouldBeNull()
        event.priceBoxOffice.shouldBeNull()
        event.free shouldBe false
    }

    @Test
    fun `tiers on the page override a free-entry phrase in the feed's prose`() {
        val event = scraper.enrich(row.copy(free = true), page("20,-/ 18,-/ 10,-")).shouldNotBeNull()

        event.priceNote shouldBe "20,-/ 18,-/ 10,-"
        event.free shouldBe false
    }

    @Test
    fun `a page without a cost line or with a line without figures keeps the feed's fields`() {
        val feedRow = row.copy(pricePresale = BigDecimal("12.00"))

        scraper.enrich(feedRow, page(null)) shouldBe feedRow
        scraper.enrich(feedRow, page("")) shouldBe feedRow
        scraper.enrich(feedRow, page("siehe Text")) shouldBe feedRow
    }

    @Test
    fun `a page with no calendar event yields null, so the row is flagged`() {
        scraper.enrich(row, Jsoup.parse("<p>Seite nicht gefunden</p>", row.sourceUrl)).shouldBeNull()
    }

    private val popsongSingers = fixtureDocument("labsaal/labsaal-event-popsong-singers.html", "https://labsaal.de/events/247-646/")

    // #6312: the text's `Karten über Eventim` link is the shop when the feed names none.
    @Test
    fun `takes the shop link of the page's text when the feed gives no ticket link`() {
        val event = scraper.enrich(row, popsongSingers).shouldNotBeNull()

        event.ticketUrl shouldBe "https://www.eventim.de/eventseries/popsong-singers-weihnachtskonzert-4205505/"
        event.priceNote shouldBe "25,-"
    }

    @Test
    fun `keeps the feed's ticket link over the page's`() {
        val feedRow = row.copy(ticketUrl = "https://www.reservix.de/tickets-x/e1")

        scraper.enrich(feedRow, popsongSingers)?.ticketUrl shouldBe feedRow.ticketUrl
    }

    @Test
    fun `takes the house's own LEO Ticket shop, past a link to the band's site`() {
        val html =
            """<div class="mec-wrap"><div class="mec-single-event-description"><p><a href="https://www.bigband.example/">Band</a>
              Karten über <a href="https://labsaal.leoticket.de/6bebb485">LEO Ticket</a></p></div></div>"""

        scraper.enrich(row, Jsoup.parse(html, row.sourceUrl))?.ticketUrl shouldBe "https://labsaal.leoticket.de/6bebb485"
    }

    @Test
    fun `takes no link to a host that sells no tickets`() {
        val html =
            """<div class="mec-wrap"><div class="mec-single-event-description"><p><a href="https://www.instagram.com/x">Instagram</a>
              <a href="https://evileventim.example/e">Karten</a></p></div></div>"""

        scraper.enrich(row, Jsoup.parse(html, row.sourceUrl))?.ticketUrl.shouldBeNull()
    }
}
