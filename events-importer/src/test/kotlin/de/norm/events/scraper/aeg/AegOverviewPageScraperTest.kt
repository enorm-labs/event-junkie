package de.norm.events.scraper.aeg

import de.norm.events.event.EventStatus
import de.norm.events.event.EventType
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.UNRESOLVED_EVENT_DATE
import de.norm.events.scraper.fixtureDocument
import de.norm.events.scraper.withWeekdayWarnings
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldStartWith
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalTime

/**
 * Unit tests for [AegOverviewPageScraper], the listing parser shared by the two Berlin AEG venues.
 *
 * Parses static snapshots of both venues' `/events/all` pages for deterministic, offline-safe
 * testing without HTTP fetching. The arena fixture keeps **all 128 rows**, sport included, so the
 * category filter is exercised on real data; the music hall fixture keeps all 66 of its own.
 */
class AegOverviewPageScraperTest {
    private val scraper = AegOverviewPageScraper()
    private val arenaUrl = "https://www.uber-arena.de/events/all"
    private val musicHallUrl = "https://www.uber-eats-music-hall.de/events/all"

    private val arenaEvents: List<ScrapedEvent> by lazy {
        scrape("uberarena-overview.html", arenaUrl, EventSource.UBER_ARENA)
    }
    private val musicHallEvents: List<ScrapedEvent> by lazy {
        scrape("ubereatsmusichall-overview.html", musicHallUrl, EventSource.UBER_EATS_MUSIC_HALL)
    }

    private fun scrape(
        fixture: String,
        baseUrl: String,
        eventSource: EventSource
    ): List<ScrapedEvent> = scraper.scrape(fixtureDocument("aeg/$fixture", baseUrl), baseUrl, eventSource)

    private fun arena(sourceId: String): ScrapedEvent = arenaEvents.first { it.sourceId == sourceId }

    private fun musicHall(sourceId: String): ScrapedEvent = musicHallEvents.first { it.sourceId == sourceId }

    @Test
    fun `drops the arena's sport fixtures and keeps everything else`() {
        // 128 rows in the fixture: 64 konzert, 15 show, 9 comedy — and 40 eishockey/basketball/sport.
        arenaEvents shouldHaveSize 88
        arenaEvents.none { it.title.contains("FIBA") } shouldBe true
    }

    @Test
    fun `keeps every music hall row but the job fair, a venue with no resident team`() {
        musicHallEvents shouldHaveSize 65
    }

    @Test
    fun `maps a fully populated arena row`() {
        val diljit = arena("uber_arena:diljit-dosanjh/2026-08-21-2000")
        diljit.title shouldBe "Diljit Dosanjh"
        diljit.eventType shouldBe EventType.CONCERT.name
        diljit.eventDate shouldBe LocalDate.of(2026, 8, 21)
        diljit.startTime shouldBe LocalTime.of(20, 0)
        diljit.sourceUrl shouldBe "https://www.uber-arena.de/events/detail/diljit-dosanjh/2026-08-21-2000"
        diljit.pricePresale shouldBe BigDecimal("83.50")
        diljit.priceNote shouldBe "ab 83,50 €"
        diljit.imageUrl!! shouldStartWith "https://www.uber-arena.de/assets/img/"
        diljit.artists.map { it.name } shouldBe listOf("Diljit Dosanjh")
    }

    @Test
    fun `maps a fully populated music hall row`() {
        val jony = musicHall("uber_eats_music_hall:jony/2026-09-15-1900")
        jony.title shouldBe "JONY"
        jony.eventType shouldBe EventType.CONCERT.name
        jony.eventDate shouldBe LocalDate.of(2026, 9, 15)
        jony.startTime shouldBe LocalTime.of(19, 0)
        jony.sourceUrl shouldBe "https://www.uber-eats-music-hall.de/events/detail/jony/2026-09-15-1900"
        // Both venues' posters are served from the arena's bucket — one tenant, one asset host.
        jony.imageUrl!! shouldStartWith "https://uber-arena.production.carbonhouse.com/assets/img/"
        jony.artists.map { it.name } shouldBe listOf("JONY")
    }

    @Test
    fun `assembles the date from the venue's separate day month and year spans`() {
        // Each span carries its own punctuation: "21." / "08." / "2026,".
        arena("uber_arena:diljit-dosanjh/2026-08-21-2000").eventDate shouldBe LocalDate.of(2026, 8, 21)
    }

    @Test
    fun `reads the music hall's German month abbreviations where the arena writes a number`() {
        // The one tenant difference in the date group: "Sep. " / "Mär " / "Jun " vs "08.".
        musicHall("uber_eats_music_hall:rebellcomedy27/2027-06-12-2000").eventDate shouldBe
            LocalDate.of(2027, 6, 12)
        musicHall("uber_eats_music_hall:jony/2026-09-15-1900").eventDate shouldBe LocalDate.of(2026, 9, 15)
    }

    @Test
    fun `types the arena's own category names`() {
        arenaEvents.map { it.eventType }.toSet() shouldBe
            setOf(EventType.CONCERT.name, EventType.SHOW.name, EventType.COMEDY.name)
        // 15 "show" rows, 9 "comedy" rows; the rest are concerts.
        arenaEvents.count { it.eventType == EventType.SHOW.name } shouldBe 15
        arenaEvents.count { it.eventType == EventType.COMEDY.name } shouldBe 9
        arenaEvents.count { it.eventType == EventType.CONCERT.name } shouldBe 64
    }

    @Test
    fun `types the music hall's rows through the platform's numeric taxonomy`() {
        // This venue publishes no `data-categoryname`, only the id: 47x konzert, 14x show,
        // 4x comedy — and one row filed under no category at all.
        musicHallEvents.count { it.eventType == EventType.CONCERT.name } shouldBe 47
        musicHallEvents.count { it.eventType == EventType.SHOW.name } shouldBe 14
        musicHallEvents.count { it.eventType == EventType.COMEDY.name } shouldBe 4
    }

    @Test
    fun `drops the job fair, a trade fair the venue filed under no category`() {
        // `STICKS & STONES - LGBTIQ+ Job - und Karrieremesse`, EVENT_SCOPE.md §3.3 (#2833).
        musicHallEvents.none { it.title.contains("Karrieremesse") } shouldBe true
        musicHallEvents.count { it.eventType == null } shouldBe 0
    }

    @Test
    fun `reads the cancellation prefix as a status and keeps it out of the title`() {
        // "ABGESAGT: Ryan Adams" — the only place either venue states a scheduling status.
        val cancelled = musicHallEvents.filter { it.status == EventStatus.CANCELLED.name }
        cancelled.map { it.title } shouldBe listOf("Arena Rave", "Ryan Adams")
        musicHallEvents.count { it.status == EventStatus.SCHEDULED.name } shouldBe 63
        arenaEvents.all { it.status == EventStatus.SCHEDULED.name } shouldBe true
    }

    // The venues name the change rather than the verb, so none of the move words reached it (#1771).
    @Test
    fun `reads a VENUE ÄNDERUNG prefix as a move and keeps it out of the title and the lineup`() {
        val row =
            """
            <html><body>
              <div class="active-date entry clearfix" data-category="3" data-categoryname="konzert" data-date="2026-09">
                <div class="info"><div class="details">
                  <div class="date"><span class="m-date__singleDate"><span class="m-date__day">23.</span><span
                      class="m-date__month">09.</span><span class="m-date__year">2026, </span><span
                      class="m-date__hour"> 20:00 Uhr</span></span></div>
                  <h3 class="event-title"><a
                      href="https://www.uber-arena.de/events/detail/jazeek-26/2026-09-23-2000">VENUE ÄNDERUNG: Jazeek</a></h3>
                </div></div>
              </div>
            </body></html>
            """.trimIndent()
        val event = scraper.scrape(Jsoup.parse(row, arenaUrl), arenaUrl, EventSource.UBER_ARENA).single()

        event.status shouldBe EventStatus.RELOCATED.name
        event.title shouldBe "Jazeek"
        // The notice is no act: it was minted as `venue-anderung-jazeek` beside the real Jazeek.
        event.artists.map { it.name } shouldBe listOf("Jazeek")
    }

    // Event 2962 was stored as `Wird`, and `WIRD` was billed as its act (#5549).
    @Test
    fun `reads a Wird verschoben prefix as a postponement and keeps it out of the title and the lineup`() {
        val row =
            """
            <html><body>
              <div class="active-date entry clearfix" data-category="3" data-categoryname="konzert" data-date="2026-11">
                <div class="info"><div class="details">
                  <div class="date"><span class="m-date__singleDate"><span class="m-date__day">25.</span><span
                      class="m-date__month">11.</span><span class="m-date__year">2026, </span><span
                      class="m-date__hour"> 20:00 Uhr</span></span></div>
                  <h3 class="event-title"><a
                      href="https://www.uber-arena.de/events/detail/konstantinos-argiros/2026-11-25-2000">Wird verschoben: Konstantinos Argiros</a></h3>
                </div></div>
              </div>
            </body></html>
            """.trimIndent()
        val event = scraper.scrape(Jsoup.parse(row, arenaUrl), arenaUrl, EventSource.UBER_ARENA).single()

        event.status shouldBe EventStatus.POSTPONED.name
        event.title shouldBe "Konstantinos Argiros"
        event.artists.map { it.name } shouldBe listOf("Konstantinos Argiros")
    }

    @Test
    fun `resolves the destination the event's own page names`() {
        // The relocation parsing already worked; a SCHEDULED status threw the answer away (#1771).
        val moved =
            ScrapedEvent(
                title = "Jazeek",
                eventDate = LocalDate.of(2026, 9, 23),
                sourceUrl = "https://www.uber-arena.de/events/detail/jazeek-26/2026-09-23-2000",
                sourceId = "uber_arena:jazeek-26/2026-09-23-2000",
                status = EventStatus.RELOCATED.name,
                description =
                    "Das Konzert von Jazeek, das am 23. September 2026 in der Uber Arena stattfinden sollte, " +
                        "wird in die Uber Eats Music Hall verlegt."
            )
        val entity = moved.toEventEntity(venueId = 1, venueSlug = "uber-arena", eventSourceId = 1)

        entity.status shouldBe EventStatus.RELOCATED.name
        entity.relocatedTo shouldBe "Uber Eats Music Hall"
    }

    @Test
    fun `keeps one production's many dates apart by the date segment in its url`() {
        // A run reuses a single slug, so only the trailing "/YYYY-MM-DD-HHMM" makes it unique.
        arenaEvents.map { it.sourceId }.toSet() shouldHaveSize arenaEvents.size
        // The music hall's Nutcracker runs eight times off one slug.
        musicHallEvents.count { it.sourceId.startsWith("uber_eats_music_hall:nussknacker-2026/") } shouldBe 8
        musicHallEvents.map { it.sourceId }.toSet() shouldHaveSize musicHallEvents.size
    }

    @Test
    fun `parses every kept row into a resolved date and start time`() {
        (arenaEvents + musicHallEvents).none { it.eventDate == UNRESOLVED_EVENT_DATE } shouldBe true
        (arenaEvents + musicHallEvents).none { it.startTime == null } shouldBe true
    }

    @Test
    fun `stores no price where the venue has not announced one`() {
        // The three arena "6K UNITED!" dates render a non-breaking space in place of the price,
        // which must not become a zero or an empty note.
        val priceless = arenaEvents.filter { it.pricePresale == null }
        priceless.map { it.title }.toSet() shouldBe setOf("6K UNITED!")
        priceless shouldHaveSize 3
        priceless.forEach { it.priceNote.shouldBeNull() }
        // The music hall simply omits the span on its two cancelled dates and JONY.
        musicHallEvents.filter { it.pricePresale == null } shouldHaveSize 3
    }

    @Test
    fun `reads the music hall's from-price out of its nested markup`() {
        // The span wraps the "ab" in an <i>: <span class="price"><i class="ab">ab</i> 45,00 €</span>.
        val somuncu = musicHall("uber_eats_music_hall:serdar-somuncu/2026-10-11-1900")
        somuncu.pricePresale shouldBe BigDecimal("45.00")
        somuncu.priceNote shouldBe "ab 45,00 €"
    }

    @Test
    fun `leaves the detail-only fields empty`() {
        val diljit = arena("uber_arena:diljit-dosanjh/2026-08-21-2000")
        diljit.doorsTime.shouldBeNull()
        diljit.description.shouldBeNull()
        diljit.ticketUrl.shouldBeNull()
    }

    @Test
    fun `returns an empty list for a page without rows`() {
        val document = Jsoup.parse("<html><body><div id='content'></div></body></html>", arenaUrl)
        scraper.scrape(document, arenaUrl, EventSource.UBER_ARENA).shouldBeEmpty()
    }

    @Test
    fun `moves a row whose weekday names the neighbouring month`() {
        // 3 September 2026 is a Thursday; the Saturday the heading names is 3 October.
        val row =
            """<div data-category="3" data-categoryname="konzert"><span class="m-date__singleDate">""" +
                """<span class="m-date__weekday">Samstag, </span><span class="m-date__day">03.</span>""" +
                """<span class="m-date__month">09.</span><span class="m-date__year">2026, </span></span>""" +
                """<h3 class="event-title"><a href="https://www.uber-arena.de/events/detail/show/2026-10-03-2000">Show</a></h3></div>"""
        val (events, warnings) = withWeekdayWarnings { scraper.scrape(Jsoup.parse(row, arenaUrl), arenaUrl, EventSource.UBER_ARENA) }

        events.single().eventDate shouldBe LocalDate.of(2026, 10, 3)
        warnings shouldHaveSize 1
    }

    private val showingEvents: List<ScrapedEvent> by lazy {
        scrape("uberarena-overview-showing.html", arenaUrl, EventSource.UBER_ARENA)
    }

    @Test
    fun `reads the arena's showing-link listing and drops its sport rows`() {
        // 126 rows: 68 Konzert, 27 Show, 10 Comedy, and 21 Eishockey, Basketball or Sport.
        showingEvents shouldHaveSize 105
        showingEvents.count { it.eventType == EventType.SHOW.name } shouldBe 27
        showingEvents.count { it.eventType == EventType.COMEDY.name } shouldBe 10
    }

    @Test
    fun `keys a showing link by its rendered date and start, as the dated links were`() {
        val sdp = showingEvents.filter { it.title == "SDP & The Capital Dance Orchestra" }
        sdp.map { it.sourceId }.take(2) shouldBe
            listOf(
                "uber_arena:sdp-the-capital-dance-orchestra/2026-12-04-1930",
                "uber_arena:sdp-the-capital-dance-orchestra/2026-12-05-1930"
            )
        sdp.first().sourceUrl shouldBe "https://www.uber-arena.de/events/detail/sdp-the-capital-dance-orchestra?showing=3891"
        sdp.first().eventDate shouldBe LocalDate.of(2026, 12, 4)
        sdp.first().startTime shouldBe LocalTime.of(19, 30)
        sdp.first().pricePresale shouldBe BigDecimal("79.90")
        sdp.first().priceNote shouldBe "ab 79,90 €"
        showingEvents.map { it.sourceId }.toSet() shouldHaveSize showingEvents.size
    }

    @Test
    fun `reads a show the arena moved a year on at its new date`() {
        // Event 16609: the old link said 2027-02-19.
        val show = showingEvents.first { it.title == "80s Super Show" }
        show.sourceId shouldBe "uber_arena:80s-super-show/2028-02-19-1800"
        show.eventDate shouldBe LocalDate.of(2028, 2, 19)
    }
}
