package de.norm.events.scraper.aeg

import de.norm.events.event.ArtistRole
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.UNRESOLVED_EVENT_DATE
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldStartWith
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.time.LocalTime

/**
 * Unit tests for [AegDetailPageScraper], the detail parser shared by the two Berlin AEG venues.
 *
 * Parses static snapshots of both venues' `/events/detail/<slug>/<YYYY-MM-DD-HHMM>` pages for
 * deterministic, offline-safe testing without HTTP fetching.
 */
class AegDetailPageScraperTest {
    private val scraper = AegDetailPageScraper()
    private val arenaUrl = "https://www.uber-arena.de/events/detail/diljit-dosanjh/2026-08-21-2000"
    private val musicHallUrl = "https://www.uber-eats-music-hall.de/events/detail/jony/2026-09-15-1900"

    private val arenaEvent: ScrapedEvent by lazy {
        scrape("uberarena-detail-diljit-dosanjh.html", arenaUrl, EventSource.UBER_ARENA)
    }
    private val musicHallEvent: ScrapedEvent by lazy {
        scrape("ubereatsmusichall-detail-jony.html", musicHallUrl, EventSource.UBER_EATS_MUSIC_HALL)
    }

    private fun scrape(
        fixture: String,
        sourceUrl: String,
        eventSource: EventSource
    ): ScrapedEvent = scraper.scrape(fixtureDocument("aeg/$fixture", sourceUrl), sourceUrl, eventSource)!!

    @Test
    fun `reads the doors time, the only place the venue states one`() {
        arenaEvent.doorsTime shouldBe LocalTime.of(18, 30)
        // The music hall renders the same line without the arena's heading wrapper.
        musicHallEvent.doorsTime shouldBe LocalTime.of(17, 30)
    }

    @Test
    fun `reads the prose description`() {
        arenaEvent.description!! shouldContain "Punjabi"
        musicHallEvent.description!! shouldContain "Aserbaidschan"
        // Each paragraph and line of the description is a line of its own (#4778).
        arenaEvent.description
            .orEmpty()
            .lines()
            .size shouldBeGreaterThan 1
        musicHallEvent.description
            .orEmpty()
            .lines()
            .size shouldBeGreaterThan 1
    }

    @Test
    fun `reads the external ticket-shop link`() {
        arenaEvent.ticketUrl!! shouldStartWith "https://queue-de.axs.com/"
        musicHallEvent.ticketUrl!! shouldStartWith "https://queue-de.axs.com/"
    }

    @Test
    fun `skips the venue's own links in the ticket block`() {
        // The music hall renders a self-link before the shop link, with identical classes, and
        // follows the block with links to other events. Only an off-host link is a ticket link.
        musicHallEvent.ticketUrl shouldBe "https://queue-de.axs.com/?c=axsde&e=4231211618132917"
    }

    @Test
    fun `derives the sourceId from the full slug including its date segment`() {
        arenaEvent.sourceId shouldBe "uber_arena:diljit-dosanjh/2026-08-21-2000"
        musicHallEvent.sourceId shouldBe "uber_eats_music_hall:jony/2026-09-15-1900"
    }

    @Test
    fun `leaves the date to the listing`() {
        // The detail page renders no date this parser reads; the listing assembled it already.
        arenaEvent.eventDate shouldBe UNRESOLVED_EVENT_DATE
        musicHallEvent.eventDate shouldBe UNRESOLVED_EVENT_DATE
    }

    @Test
    fun `keeps the venue-suffixed heading for the importer to replace`() {
        // "Diljit Dosanjh in der Uber Arena" / "JONY live in der Uber Eats Music Hall" — the
        // listing's cleaner act name wins at the merge.
        arenaEvent.title shouldContain "in der Uber Arena"
        musicHallEvent.title shouldContain "in der Uber Eats Music Hall"
        arenaEvent.artists.shouldBeEmpty()
        musicHallEvent.artists.shouldBeEmpty()
    }

    @Test
    fun `bills a Line Up list of one act per line, in page order`() {
        val event =
            scrape(
                "uberarena-detail-90s-super-show.html",
                "https://www.uber-arena.de/events/detail/90s-super-show-2027/2027-02-20-1700",
                EventSource.UBER_ARENA
            )
        event.artists.map { it.name } shouldBe
            listOf(
                "Eiffel 65",
                "Haddaway",
                "Whigfield",
                "East 17",
                "Lou Bega",
                "Oli P.",
                "Masterboy & Beatrix Delgado",
                "Fun Factory",
                "Bellini",
                "Charlie Lownoise",
                "DJ Tomekk"
            )
        event.artists.map { it.role }.toSet() shouldBe setOf(ArtistRole.HEADLINER)
    }

    @Test
    fun `bills a Line Up list that shares one line, split on its commas`() {
        val event =
            scrape(
                "uberarena-detail-beste-comedians.html",
                "https://www.uber-arena.de/events/detail/beste-comedians-26/2026-12-01-2000",
                EventSource.UBER_ARENA
            )
        event.artists.map { it.name } shouldBe
            listOf("Markus Krebs", "Nico Stank", "Osana Yaran", "Cindy aus Marzahn", "Atze Schröder", "Kristina Bogansky", "Tahnee")
    }

    @Test
    fun `bills nothing for a Line Up link without the label's colon`() {
        // Die Schlagernacht des Jahres links its bill: "…finden Sie hier: <a>Line Up</a>".
        val event =
            scrape(
                "uberarena-detail-schlagernacht.html",
                "https://www.uber-arena.de/events/detail/schlagernacht-2026/2026-11-21-1800",
                EventSource.UBER_ARENA
            )
        event.artists.shouldBeEmpty()
    }

    @Test
    fun `reads the Line Up list to the end of its paragraph only`() {
        val html =
            """
            <h1 class="summary">Show in der Uber Arena</h1>
            <div class="event_body">
              <p>Intro.<br>Line-up: A, B<br>C &amp; D</p>
              <p>Tickets gibt es ab sofort.</p>
            </div>
            """.trimIndent()
        val event = scraper.scrape(Jsoup.parse(html, arenaUrl), arenaUrl, EventSource.UBER_ARENA)!!
        // Two lines, so each is one act, the comma included.
        event.artists.map { it.name } shouldBe listOf("A, B", "C & D")
    }

    @Test
    fun `reads one act per paragraph after a label alone in its paragraph, up to a blank or a sentence`() {
        // Event 16609, the page as read on 2026-12-04: the title was billed.
        val acts = listOf("Dieter Bohlen", "Sandra", "Nik Kershaw", "Samantha Fox", "ABC Bad", "Boys Blue", "Den Harrow", "Markus")

        fun billed(tail: String): List<ScrapedArtist> {
            val html =
                """
                <h1 class="summary">80s Super Show</h1>
                <div class="event_description">
                  <p>Die 80s Super Show bringt das Lebensgefühl eines ganzen Jahrzehnts auf die Bühne.</p>
                  <p><strong>Premium Tickets sind jetzt erhältlich.</strong></p>
                  <p>Line-up:</p>${acts.joinToString("") { "<p>$it</p>" }}$tail
                </div>
                """.trimIndent()
            return scraper.scrape(Jsoup.parse(html, arenaUrl), arenaUrl, EventSource.UBER_ARENA)!!.artists
        }

        billed("").map { it.name } shouldBe acts
        billed("").map { it.role }.toSet() shouldBe setOf(ArtistRole.HEADLINER)
        billed("<p></p><p>Oli P.</p>").map { it.name } shouldBe acts
        billed("<p>Tickets gibt es ab sofort an allen bekannten Vorverkaufsstellen.</p>").map { it.name } shouldBe acts
        billed("<p>Oli P.</p>").map { it.name } shouldBe acts + "Oli P."
    }

    @Test
    fun `bills the acts of a Support Act paragraph as support, not a support act in prose`() {
        val html =
            """
            <h1 class="summary">The Human League live in der Uber Eats Music Hall</h1>
            <div class="event_body">
              <p>Die Band spielt ohne Support Act: wie früher.</p>
              <p><strong>Support Act: Blancmange</strong></p>
              <p>SUPPORT: PERIPHERY &amp; Vildjharta<br>Opener: Bleed from Within</p>
            </div>
            """.trimIndent()
        val event = scraper.scrape(Jsoup.parse(html, musicHallUrl), musicHallUrl, EventSource.UBER_EATS_MUSIC_HALL)!!
        event.artists.map { it.name } shouldBe listOf("Blancmange", "PERIPHERY", "Vildjharta", "Bleed from Within")
        event.artists.map { it.role }.toSet() shouldBe setOf(ArtistRole.SUPPORT)
    }

    @Test
    fun `states no price of its own`() {
        arenaEvent.pricePresale.shouldBeNull()
        arenaEvent.startTime.shouldBeNull()
        musicHallEvent.pricePresale.shouldBeNull()
        musicHallEvent.startTime.shouldBeNull()
    }

    @Test
    fun `returns null for a page without an event heading`() {
        val document = Jsoup.parse("<html><body><div id='content'></div></body></html>", arenaUrl)
        scraper.scrape(document, arenaUrl, EventSource.UBER_ARENA).shouldBeNull()
    }

    @Test
    fun `reads the arena's showing page, its description and the named showing's ticket link`() {
        val url = "https://www.uber-arena.de/events/detail/sdp-the-capital-dance-orchestra?showing=3892"
        val sdp = scrape("uberarena-detail-sdp-showing.html", url, EventSource.UBER_ARENA)
        sdp.title shouldContain "SDP"
        sdp.description.shouldNotBeNull()
        // One ticket panel per date: the Standard ticket of 3891 is 4231211618186210, of 3892 4231211618186249.
        sdp.ticketUrl shouldBe "https://queue-de.axs.com/?c=axsde&e=4231211618186249"
        // The new page states no doors time.
        sdp.doorsTime.shouldBeNull()
    }

    @Test
    fun `reads the first ticket panel when the link names no showing`() {
        val url = "https://www.uber-arena.de/events/detail/80s-super-show"
        val show = scrape("uberarena-detail-80s-super-show.html", url, EventSource.UBER_ARENA)
        show.description!! shouldContain "19. Februar 2028"
        show.ticketUrl shouldBe "https://queue-de.axs.com/?c=axsde&e=4231211618290931"
    }
}
