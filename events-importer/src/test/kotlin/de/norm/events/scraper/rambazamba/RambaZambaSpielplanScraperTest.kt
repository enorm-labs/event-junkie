package de.norm.events.scraper.rambazamba

import de.norm.events.common.BERLIN
import de.norm.events.event.EventType
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldEndWith
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime

class RambaZambaSpielplanScraperTest {
    private val baseUrl = "https://www.rambazamba-theater.de/de/spielplan"
    private val clock = Clock.fixed(ZonedDateTime.of(2026, 12, 22, 12, 0, 0, 0, BERLIN).toInstant(), BERLIN)
    private val events = RambaZambaSpielplanScraper(clock).scrape(fixtureDocument("rambazamba/rambazamba-spielplan.html", baseUrl), baseUrl)

    @Test
    fun `reads every performance on the Spielplan`() {
        events shouldHaveSize 20
    }

    @Test
    fun `reads a performance with its title joined from one span per letter`() {
        val rocky = events.first()
        rocky.title shouldBe "The Rocky Horror Drag Show"
        rocky.eventDate shouldBe LocalDate.of(2026, 12, 22)
        rocky.startTime shouldBe LocalTime.of(19, 30)
        rocky.eventType shouldBe EventType.SHOW.name
        rocky.subtitle shouldBe null
        rocky.sourceUrl shouldBe "https://www.rambazamba-theater.de/de/spielplan/the-rocky-horror-drag-show-22-12-2026"
        rocky.sourceId shouldBe "rambazamba:the-rocky-horror-drag-show-2026-12-22-1930"
        rocky.ticketUrl shouldBe
            "https://rambazamba-theater.reservix.de/tickets-the-rocky-horror-drag-show-in-berlin-rambazamba-theater-am-22-12-2026/e2623795"
        rocky.imageUrl!! shouldEndWith "/rocky-horror-show/bba631a620-1762873299/rocky_horror_drag_show_704_web.jpg"
    }

    @Test
    fun `keeps a performance's label out of the title`() {
        val premiere = events.single { it.sourceUrl.endsWith("kasimir-und-karoline-16-01-2027") }
        premiere.title shouldBe "Kasimir und Karoline"
        premiere.subtitle shouldBe "Premiere"
    }

    @Test
    fun `types a karaoke night as a party`() {
        val karaoke = events.single { it.sourceUrl.endsWith("discosyndrom-29-01-2027") }
        karaoke.title shouldBe "Discosyndrom"
        karaoke.subtitle shouldBe "Karaoke für alle"
        karaoke.eventType shouldBe EventType.PARTY.name
        karaoke.ticketUrl shouldBe null
    }

    @Test
    fun `takes the year from the weekday, not from a mistyped page slug`() {
        val mord = events.single { it.sourceUrl.endsWith("mord-im-regionalexpress-06-02-5027") }
        mord.eventDate shouldBe LocalDate.of(2027, 2, 6)
        mord.sourceId shouldBe "rambazamba:mord-im-regionalexpress-2027-02-06-1930"
    }

    @Test
    fun `dates a performance whose page slug has no date`() {
        val drag = events.single { it.sourceUrl.endsWith("/drag-it-up") }
        drag.eventDate shouldBe LocalDate.of(2027, 1, 23)
        drag.startTime shouldBe LocalTime.of(22, 0)
        drag.sourceId shouldBe "rambazamba:drag-it-up-2027-01-23-2200"
    }

    @Test
    fun `keys a production by its slug, whatever date shape the performance page carries`() {
        listOf("xyz", "xyz-06-03", "xyz-06-03-2026", "xyz-06-02-5027", "xyz10-03").forEach {
            RambaZambaSpielplanScraper.productionSlug("https://www.rambazamba-theater.de/de/spielplan/$it/") shouldBe "xyz"
        }
        RambaZambaSpielplanScraper.productionSlug("https://x/de/spielplan/laengsten10-03") shouldBe "laengsten"
    }

    @Test
    fun `keeps a slug without a trailing day and month whole`() {
        RambaZambaSpielplanScraper.productionSlug("https://x/de/spielplan/drag-it-up") shouldBe "drag-it-up"
        RambaZambaSpielplanScraper.productionSlug("https://x/de/spielplan/4bdc692f4e-1713358569") shouldBe "4bdc692f4e-1713358569"
        RambaZambaSpielplanScraper.productionSlug("https://x/de/spielplan/richard-iii-28-01-2027") shouldBe "richard-iii"
    }
}
