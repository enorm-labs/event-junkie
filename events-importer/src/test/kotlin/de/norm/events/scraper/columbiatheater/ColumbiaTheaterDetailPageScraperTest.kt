package de.norm.events.scraper.columbiatheater

import de.norm.events.event.ArtistRole
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldStartWith
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalTime

/**
 * Unit tests for [ColumbiaTheaterDetailPageScraper].
 *
 * Uses real `/event/<slug>/` snapshots covering the page variants that matter: a plain concert
 * (with a doubled ticket `href`), a show with media presenters, a cancelled show, a relocated show
 * with no times and no ticket block, a rescheduled show whose header carries both its old and
 * its new date, and a sold-out show whose ticket block is a status notice.
 */
class ColumbiaTheaterDetailPageScraperTest {
    private val scraper = ColumbiaTheaterDetailPageScraper()

    private fun scrape(
        fixture: String,
        slug: String
    ): ScrapedEvent? {
        val url = "https://columbia-theater.de/event/$slug/"
        return scraper.scrape(fixtureDocument("columbiatheater/$fixture", url), url)
    }

    @Test
    fun `parses every field of a plain concert page`() {
        val soulfly = scrape("columbiatheater-detail-concert.html", "20260803-soulfly")
        soulfly.shouldNotBeNull()
        soulfly.title shouldBe "Soulfly"
        soulfly.subtitle shouldBe "Tribal Technology Tour 2026 | Support: Botulism"
        soulfly.eventType shouldBe "CONCERT"
        soulfly.eventDate shouldBe LocalDate.of(2026, 8, 3)
        soulfly.startTime shouldBe LocalTime.of(20, 0)
        soulfly.doorsTime shouldBe LocalTime.of(19, 0)
        soulfly.status shouldBe "SCHEDULED"
        soulfly.sourceId shouldBe "columbia_theater:20260803-soulfly"
        soulfly.imageUrl shouldBe "https://columbia-theater.de/wp-content/uploads/2026/05/image-1024x683.webp"
        soulfly.description.shouldNotBeNull() shouldStartWith "Mit der Tribal Technology Tour 2026"
        // Each paragraph of the description is a line of its own (#4778).
        soulfly.description
            .shouldNotBeNull()
            .lines()
            .size shouldBeGreaterThan 1
        soulfly.artists shouldContainExactly
            listOf(
                ScrapedArtist("Soulfly", ArtistRole.HEADLINER, titleDerived = true),
                ScrapedArtist("Botulism", ArtistRole.SUPPORT)
            )
        soulfly.promoters.shouldBeEmpty()
        soulfly.soldOut shouldBe false
    }

    @Test
    fun `reads a sold-out show from the notice that replaces its ticket links`() {
        val diceActors = scrape("columbiatheater-detail-sold-out.html", "20270116-dice-actors-live-on-stage")
        diceActors.shouldNotBeNull()
        diceActors.soldOut shouldBe true
        diceActors.status shouldBe "SCHEDULED"
        diceActors.ticketUrl.shouldBeNull()
        diceActors.eventDate shouldBe LocalDate.of(2027, 1, 16)
    }

    @Test
    fun `does not read a ticket notice without a sold-out marker as sold out`() {
        val url = "https://columbia-theater.de/event/20270116-dice-actors-live-on-stage/"
        val html =
            """
            <div class="event-content"><h1 class="header-title">Dice Actors</h1>
            <div class="event-tickets"><div class="ticket-status"><p>Tickets nur an der Abendkasse</p></div></div></div>
            """.trimIndent()
        scraper.scrape(Jsoup.parse(html, url), url).shouldNotBeNull().soldOut shouldBe false
    }

    @Test
    fun `keeps only the first URL of a doubled ticket href`() {
        val soulfly = scrape("columbiatheater-detail-concert.html", "20260803-soulfly")
        soulfly.shouldNotBeNull().ticketUrl shouldBe
            "https://www.eventim.de/noapp/event/soulfly-tribal-technology-tour-2026-columbia-theater-21730842/" +
            "?affiliate=SZ3&utm_campaign=SzeneTickets+GmbH&utm_source=SZ3&utm_medium=dp"
    }

    @Test
    fun `reads the link of the local promoter button`() {
        scrape("columbiatheater-detail-concert.html", "20260803-soulfly").shouldNotBeNull().promoterLinks shouldBe listOf("https://trinitymusic.de")
        scrape("columbiatheater-detail-postponed.html", "20270325-kmfdm").shouldNotBeNull().promoterLinks shouldBe listOf("https://berlinkonzerte.de")
    }

    @Test
    fun `reads no promoter link from a page without the button`() {
        scrape("columbiatheater-detail-sold-out.html", "20270116-dice-actors-live-on-stage").shouldNotBeNull().promoterLinks shouldBe emptyList()
    }

    @Test
    fun `reads the media presenters from the praesentiert-von credit`() {
        val temples = scrape("columbiatheater-detail-presenters.html", "20261029-temples")
        temples.shouldNotBeNull()
        temples.promoters shouldContainExactly listOf("DIFFUS", "Bedroomdisco", "MusikBlog", "FluxFM", "Musikexpress")
        temples.ticketUrl shouldBe
            "https://www.eventim.de/event/temples-2026-uk-eu-bliss-tour-columbia-theater-21537121/?affiliate=SZ3"
        temples.artists shouldContainExactly
            listOf(
                ScrapedArtist("Temples", ArtistRole.HEADLINER, titleDerived = true),
                ScrapedArtist("Jewls", ArtistRole.SUPPORT)
            )
    }

    @Test
    fun `reads a cancelled show and its Special Guest billing row`() {
        val oreillys = scrape("columbiatheater-detail-cancelled.html", "20261002-the-oreillys-and-the-paddyhats")
        oreillys.shouldNotBeNull()
        oreillys.status shouldBe "CANCELLED"
        oreillys.ticketUrl.shouldBeNull()
        oreillys.startTime shouldBe LocalTime.of(20, 0)
        oreillys.artists shouldContainExactly
            listOf(
                ScrapedArtist("The O'Reillys and The Paddyhats", ArtistRole.HEADLINER, titleDerived = true),
                ScrapedArtist("Harpyie", ArtistRole.SUPPORT)
            )
    }

    @Test
    fun `reads a relocated show whose header line carries no times`() {
        val turbopaolo = scrape("columbiatheater-detail-relocated.html", "20260928-turbopaolo")
        turbopaolo.shouldNotBeNull()
        turbopaolo.status shouldBe "RELOCATED"
        turbopaolo.eventDate shouldBe LocalDate.of(2026, 9, 28)
        turbopaolo.startTime.shouldBeNull()
        turbopaolo.doorsTime.shouldBeNull()
        turbopaolo.description.shouldNotBeNull()
    }

    @Test
    fun `takes the new date, not the header's previous date, for a rescheduled show`() {
        val kmfdm = scrape("columbiatheater-detail-postponed.html", "20270325-kmfdm")
        kmfdm.shouldNotBeNull()
        kmfdm.status shouldBe "POSTPONED"
        kmfdm.eventDate shouldBe LocalDate.of(2027, 3, 25)
        kmfdm.startTime shouldBe LocalTime.of(20, 0)
        kmfdm.doorsTime shouldBe LocalTime.of(19, 0)
        // The page's ticket href concatenates the old and the new shop link.
        kmfdm.ticketUrl shouldBe "https://www.eventim.de/event/kmfdm-europe-20262027-columbia-theater-20909224/"
        // This page's blurb is empty, so no description is stored.
        kmfdm.description.shouldBeNull()
        kmfdm.subtitle.shouldBeNull()
    }

    private fun scrapeBlurb(vararg paragraphs: String): ScrapedEvent {
        val url = "https://columbia-theater.de/event/20261211-dillon/"
        val blurb = paragraphs.joinToString("") { "<p>$it</p>" }
        val html = """<div class="event-content"><h1 class="header-title">Dillon</h1><div class="event-text text">$blurb</div></div>"""
        return scraper.scrape(Jsoup.parse(html, url), url).shouldNotBeNull()
    }

    @Test
    fun `reads the price line a blurb prints, and keeps its fee tail as the note`() {
        val dillon =
            scrapeBlurb(
                "11.12.2026 Berlin – Columbia Theater",
                "Der Vorverkauf beginnt am Freitag, 31.07.2026 ab 11:00 Uhr",
                "Ticketpreis 36,- Euro zzgl. Gebühren",
                "Tickets erhältlich auf eventim.de"
            )
        dillon.pricePresale shouldBe BigDecimal("36")
        dillon.priceBoxOffice.shouldBeNull()
        dillon.priceNote shouldBe "Ticketpreis 36,- Euro zzgl. Gebühren"

        val verivery = scrapeBlurb("Doors: 18:30", "Start: 19:30", "GA Ticket: € 45,00 plus sales fees")
        verivery.pricePresale shouldBe BigDecimal("45.00")
        verivery.priceBoxOffice.shouldBeNull()
        verivery.priceNote shouldBe "GA Ticket: € 45,00 plus sales fees"

        val nieUndNimmer = scrapeBlurb("Ab dem 26. Januar 2026 heißt es: Komm vorbei", "Abendkasse: 40,00 €")
        nieUndNimmer.pricePresale.shouldBeNull()
        nieUndNimmer.priceBoxOffice shouldBe BigDecimal("40.00")
        nieUndNimmer.priceNote.shouldBeNull()
    }

    @Test
    fun `stores no price for a blurb without a price line`() {
        val soulfly = scrape("columbiatheater-detail-concert.html", "20260803-soulfly").shouldNotBeNull()
        soulfly.pricePresale.shouldBeNull()
        soulfly.priceBoxOffice.shouldBeNull()
        soulfly.priceNote.shouldBeNull()
    }

    @Test
    fun `returns null for a page without an event content block`() {
        val url = "https://columbia-theater.de/event/20260803-soulfly/"
        scraper.scrape(Jsoup.parse("<html><body><main></main></body></html>", url), url).shouldBeNull()
    }
}
