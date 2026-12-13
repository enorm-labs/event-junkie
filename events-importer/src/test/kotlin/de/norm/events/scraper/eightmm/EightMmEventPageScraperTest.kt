package de.norm.events.scraper.eightmm

import de.norm.events.artist.canonicalArtistName
import de.norm.events.event.ArtistRole
import de.norm.events.event.EventType
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldStartWith
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.LocalTime

class EightMmEventPageScraperTest {
    private val scraper = EightMmEventPageScraper()

    private fun listed(title: String) =
        ScrapedEvent(
            title = title,
            eventDate = LocalDate.of(2026, 10, 17),
            startTime = LocalTime.of(19, 0),
            sourceUrl = "https://www.8mmbar.de/program/2026/10/17/x",
            sourceId = "eight_mm:x"
        )

    @Test
    fun `reads the blurb and the doors and show times`() {
        val event = scraper.enrich(listed("RMFC LIVE in 8MM"), fixtureDocument("eightmm/eightmm-event-rmfc.html", "https://www.8mmbar.de/program"))

        event.description!! shouldStartWith "ROUGH’n’ROLL Concerts presents:\n\nR.M.F.C. (Sydney, Australia)"
        event.description shouldContain "Aftershow DJ set Liam Carrol"
        event.doorsTime shouldBe LocalTime.of(19, 0)
        event.startTime shouldBe LocalTime.of(20, 30)
    }

    @Test
    fun `bills a festival day from the blurb's line-up list`() {
        // Event 12287: the title names the day, and the acts are only in the blurb.
        val html =
            """
            <article class="eventitem"><div class="eventitem-column-content"><div class="sqs-html-content">
            <p>8MM Fest returns for two nights.</p><p>Line up -</p>
            <p>ABIGAIL TOLL / ACTIVEMIRROR / BLACK BORDELLO /CALVIN LOVE / I WANT POETRY / YARD + MORE</p>
            </div></div></article>
            """.trimIndent()

        val event = scraper.enrich(listed("8MM FEST DAY 1"), Jsoup.parse(html))

        event.artists.map { it.name } shouldBe
            listOf("Abigail Toll", "Activemirror", "Black Bordello", "Calvin Love", "I Want Poetry", "Yard")
    }

    @Test
    fun `drops the bracket after an act in the line-up list`() {
        // The 8MM Fest warm-up show on 2026-11-12, whose blurb bills the Copenhagen act as `WEDDING (CPN)`.
        val html =
            """
            <article class="eventitem"><div class="eventitem-column-content"><div class="sqs-html-content">
            <p>Line up - WEDDING (CPN) / LYZZA / MAF</p>
            </div></div></article>
            """.trimIndent()

        val event = scraper.enrich(listed("8MM Fest WARM UP SHOW"), Jsoup.parse(html))

        event.artists.map { it.name } shouldBe listOf("Wedding", "Lyzza", "Maf")
    }

    @Test
    fun `keeps the acts a house-frame title bills over a line-up list`() {
        val html =
            """<article class="eventitem"><div class="eventitem-column-content"><div class="sqs-html-content"><p>Line up: SOMEONE ELSE</p></div></div></article>"""
        val listed = listed("8MM Live: SOFT PALMS").copy(artists = listOf(ScrapedArtist(name = "SOFT PALMS", role = ArtistRole.HEADLINER)))

        scraper.enrich(listed, Jsoup.parse(html)).artists.map { it.name } shouldBe listOf("SOFT PALMS")
    }

    private fun billed(
        title: String,
        blurb: String = "<p>A blurb.</p>",
        eventType: EventType = EventType.CONCERT
    ) = scraper
        .enrich(
            listed(title).copy(eventType = eventType.name),
            Jsoup.parse("""<article class="eventitem"><div class="eventitem-column-content"><div class="sqs-html-content">$blurb</div></div></article>""")
        ).artists

    // Event 15198.
    @Test
    fun `bills the act in front of Live plus`() {
        val act = billed("Martin Bisi Band Live plus the screening of short film BC45").single()

        act.name shouldBe "Martin Bisi Band"
        act.role shouldBe ArtistRole.HEADLINER
        act.titleDerived shouldBe true
        // A night's frame in front of the act is no part of its name.
        billed("Playroom: BLANCO TETA Live plus friends").shouldBeEmpty()
        billed("A Night with BLANCO TETA Live plus friends").shouldBeEmpty()
    }

    // Event 15197.
    @Test
    fun `bills the act after LIVE and a dash`() {
        val act = billed("PLAYROOM LIVE - BLANCO TETA").single()

        canonicalArtistName(act.name) shouldBe "Blanco Teta"
        act.role shouldBe ArtistRole.HEADLINER
        act.titleDerived shouldBe true
        billed("PLAYROOM LIVE - BLANCO TETA (CANCELLED)").map { it.name } shouldBe listOf("BLANCO TETA")
        billed("PLAYROOM LIVE - TBA").shouldBeEmpty()
    }

    // Event 15196.
    @Test
    fun `bills the act between with and LIVE, and not the house's DJs`() {
        val act = billed("24 Years 8MM with LES BIG BYRD LIVE + 8MM All star Djs").single()

        canonicalArtistName(act.name) shouldBe "Les Big Byrd"
        act.role shouldBe ArtistRole.HEADLINER
        act.titleDerived shouldBe true
        billed("PLAYROOM LIVE - BLANCO TETA + 8MM All star Djs").map { it.name } shouldBe listOf("BLANCO TETA")
    }

    // Events 16732 and 16729.
    @Test
    fun `bills the act between a pres colon or a dash and a title-final LIVE`() {
        val act = billed("Jukebox baby pres: SUPERBESSE live").single()

        canonicalArtistName(act.name) shouldBe "Superbesse"
        act.role shouldBe ArtistRole.HEADLINER
        act.titleDerived shouldBe true
        billed("JukeBox Baby Night - X♡♡ LIVE").map { it.name } shouldBe listOf("X♡♡")
        billed("Night pres: TBA LIVE").shouldBeEmpty()
        // The other upcoming 8MM concert titles of 2026-12-04 keep billing nobody here.
        billed("8MM Live: HOT COUTURE").shouldBeEmpty()
        billed("8MM + Shameless Limitless pres: SPECTRES").shouldBeEmpty()
        billed("8MM Live: Plainhead + Lola + Yves (Dj set)").shouldBeEmpty()
    }

    @Test
    fun `bills the act of a running-order line that ends in LIVE (event 17766)`() {
        val blurb = "<p>30.12.2026<br>@8mmbar</p><p>19.00 Doors<br>20.30 Avishag Cohen Rodrigues- LIVE<br>22.00 DJ set by @maddievil_ &amp; @danejoe_baby</p>"

        billed("JukeBox Baby pres: Avishag Cohen Rodrigues", blurb = blurb).map { it.name to it.role } shouldBe
            listOf("Avishag Cohen Rodrigues" to ArtistRole.HEADLINER)
        billed("JukeBox Baby pres: Avishag Cohen Rodrigues", blurb = blurb, eventType = EventType.PARTY).shouldBeEmpty()
    }

    @Test
    fun `a title in no LIVE shape bills nobody`() {
        billed("KOROWA — A Night of Live and Dark Sounds").shouldBeEmpty()
        billed("Romantic Fiction and Reformation Club present: Equinoxious live at 8MM.").shouldBeEmpty()
        billed("8MM X UNKNOWN CALLERS HALLOWEEN").shouldBeEmpty()
        billed("A Very Long Night of ${"Endless ".repeat(40)}Feedback LIVE").shouldBeEmpty()
    }

    @Test
    fun `reads a LIVE title only on a concert, and after the line-up list`() {
        billed("PLAYROOM LIVE - BLANCO TETA", eventType = EventType.PARTY).shouldBeEmpty()
        billed("PLAYROOM LIVE - BLANCO TETA", blurb = "<p>Line up - YARD / LYZZA</p>").map { it.name } shouldBe listOf("Yard", "Lyzza")
        billed("PLAYROOM LIVE - BLANCO TETA", blurb = "").map { it.name } shouldBe listOf("BLANCO TETA")
    }

    private fun ticketUrl(
        blurb: String,
        listed: ScrapedEvent = listed("RMFC LIVE in 8MM")
    ) = scraper
        .enrich(
            listed,
            Jsoup.parse(
                """<article class="eventitem"><a href="https://www.eventim-light.com/de/a/1/e/outside">Map</a>
                <div class="eventitem-column-content"><div class="sqs-html-content">$blurb</div></div></article>
                <footer><div class="sqs-html-content"><a href="https://www.eventim-light.com/de/a/1">Tickets</a></div></footer>"""
            )
        ).ticketUrl

    // Event 15198.
    @Test
    fun `reads a ticket shop's link from the blurb`() {
        val shop = "https://www.eventim-light.com/de/a/5f002783c9f8d46492128f51/e/6ac76eb3b6cf4c5d7dcdf4b2"

        ticketUrl("""<p>Live show: 21:00</p><p><a href="$shop">$shop</a></p>""") shouldBe shop
        ticketUrl("""<p><a href="https://www.instagram.com/8mmbar/">8mmbar</a> <a href="$shop">Tickets</a></p>""") shouldBe shop
        ticketUrl("""<p><a href="$shop">Tickets</a> <a href="https://www.tixforgigs.com/Event/1">More</a></p>""") shouldBe shop
        // A linked poster with no text beside it.
        ticketUrl("""<a href="$shop"><img src="x.jpg"></a>""") shouldBe shop
    }

    @Test
    fun `reads no ticket link from any other link of the blurb`() {
        ticketUrl("""<p>Tickets: <a href="https://www.instagram.com/8mmbar/">8mmbar</a></p>""").shouldBeNull()
        ticketUrl("""<p><a href="https://noteventim-light.com/e/1">x</a> <a href="/program">y</a> <a href="mailto:w-masked@example.de">z</a></p>""")
            .shouldBeNull()
        ticketUrl("""<p><a href="https://www.instagram.com/eventim-light.com">x</a></p>""").shouldBeNull()
        ticketUrl("<p>A blurb.</p>").shouldBeNull()
        ticketUrl("").shouldBeNull()
        scraper
            .enrich(listed("RMFC LIVE in 8MM"), fixtureDocument("eightmm/eightmm-event-rmfc.html", "https://www.8mmbar.de/program"))
            .ticketUrl
            .shouldBeNull()
    }

    @Test
    fun `keeps a ticket link the listed event has`() {
        val listed = listed("RMFC LIVE in 8MM").copy(ticketUrl = "https://example.de/tickets")

        ticketUrl("""<p><a href="https://www.eventim-light.com/de/a/1/e/2">Tickets</a></p>""", listed) shouldBe "https://example.de/tickets"
        ticketUrl("<p>A blurb.</p>", listed) shouldBe "https://example.de/tickets"
    }

    @Test
    fun `a page without a blurb leaves the listed event`() {
        val listed = listed("JEFF CLARK (BLACK LIPS) SUNDAY'S IN OCTOBER DJ RESIDENCY")

        val event = scraper.enrich(listed, fixtureDocument("eightmm/eightmm-event-residency.html", "https://www.8mmbar.de/program"))

        event shouldBe listed
        event.description.shouldBeNull()
    }
}
