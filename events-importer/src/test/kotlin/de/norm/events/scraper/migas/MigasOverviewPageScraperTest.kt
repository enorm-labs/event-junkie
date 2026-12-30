package de.norm.events.scraper.migas

import de.norm.events.event.ArtistRole
import de.norm.events.event.EventType
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.collections.shouldNotBeEmpty
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldStartWith
import org.jsoup.Jsoup
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.time.LocalDate
import java.time.LocalTime

/**
 * Unit tests for [MigasOverviewPageScraper], against a real snapshot of `/program/`.
 *
 * No clock is pinned: unlike the retro listings, migas states a full ISO year in the calendar
 * button's `data-start-date`, so nothing here infers a year. The remaining tests guard the two
 * things the page shape makes easy to get wrong — reading the lazy-loaded `data-src` rather than the
 * placeholder `src`, and keeping an album-playback title out of the artist table.
 *
 * The snapshot is the live page with its `<script>` elements removed — 44% of the bytes, none of
 * them inside `.events-list`, so the parsed markup is byte-identical. They are dropped because the
 * page inlines WordPress core's `wp-emoji-loader`, whose DOM handling CodeQL flags as a
 * high-severity XSS finding on every scan of the fixture. **Do not re-capture the page to "restore"
 * them.**
 */
class MigasOverviewPageScraperTest {
    private val scraper = MigasOverviewPageScraper()
    private val baseUrl = "https://migas.berlin/program/"
    private lateinit var events: List<ScrapedEvent>

    @BeforeEach
    fun setUp() {
        events = scraper.scrape(fixtureDocument("migas/migas-overview.html", baseUrl))
    }

    private fun event(title: String): ScrapedEvent = events.first { it.title == title }

    @Test
    fun `scrape extracts every event on the page`() {
        events shouldHaveSize 10
    }

    @Test
    fun `scrape maps a guest listening session with all its fields`() {
        val session = event("SITAAD")

        session.eventDate shouldBe LocalDate.of(2026, 8, 5)
        session.startTime shouldBe LocalTime.of(20, 0)
        session.eventType shouldBe EventType.OTHER.name
        session.sourceUrl shouldBe "https://migas.berlin/event/sitaad/"
        session.sourceId shouldBe "migas:sitaad"
        session.imageUrl shouldBe
            "https://migas.berlin/wp-content/uploads/2026/07/5.08-live-listening-session-SITAAD-collab-@sitaadstudio-550x395.jpeg"
        session.description!! shouldContain "Somali funk, Ethio-jazz, Sudanese pop"
        session.artists shouldContainExactly listOf(ScrapedArtist(name = "SITAAD", role = ArtistRole.DJ, titleDerived = true))
    }

    @Test
    fun `scrape types a playing night as a party and bills its selector as a DJ`() {
        val night = event("vip client")

        night.eventType shouldBe EventType.PARTY.name
        night.eventDate shouldBe LocalDate.of(2026, 8, 6)
        night.sourceId shouldBe "migas:vip-client"
        night.artists shouldContainExactly listOf(ScrapedArtist(name = "vip client", role = ArtistRole.DJ, titleDerived = true))
    }

    @Test
    fun `scrape splits a co-billed selector pair into two DJs`() {
        event("eric.a & llupe").artists shouldContainExactly
            listOf(
                ScrapedArtist(name = "eric.a", role = ArtistRole.DJ, titleDerived = true),
                ScrapedArtist(name = "llupe", role = ArtistRole.DJ, titleDerived = true)
            )
    }

    @Test
    fun `scrape mints no artist for an album playback night`() {
        // The title names the record being played, not an act appearing at the venue.
        val playback = events.first { it.title.startsWith("Kyuss") }

        playback.title shouldBe "Kyuss – Blues for the Red Sun (Elektra/Asylum Records, 1992 • 52 min • vinyl)"
        playback.eventType shouldBe EventType.OTHER.name
        playback.artists.shouldBeEmpty()
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "Led Zeppelin: Led Zeppelin IV (Atlantic Recording Corporations, 1971 • 42min • vinyl)",
            "Dolly Parton: Jolene (Sony, 1974 • 25min • lossess)",
            "B O D I E S, Kat Frankie: B O D I E S (Groenland Records, 2024 • 30min • lossless)",
            "Apollo: Atmospheres And Soundtracks (Extended Edition) (Universal, 1983 • 1h 30min • vinyl)",
            "Vangelis: Blade Runner (Music From The Original Soundtrack) (Warner music, 1994 • 58min • vinyl)",
            "Mac Miller – Swimming (Warner Records Inc., 2018 • 58 min • vinyl)"
        ]
    )
    fun `scrape mints no artist for an album playback with a colon or a dash`(title: String) {
        val playback = scrapeOne(title = title, category = "listening session")

        playback.title shouldBe title
        playback.artists.shouldBeEmpty()
    }

    @Test
    fun `scrape keeps billing an act whose title has a colon but no release year`() {
        scrapeOne(title = "Borga Highlife: listening beyond the Default", category = "listening session").artists.shouldNotBeEmpty()
    }

    @Test
    fun `scrape mints no artist for a various-artists compilation playback`() {
        events.first { it.title.startsWith("Various") }.artists.shouldBeEmpty()
    }

    @Test
    fun `scrape mints no artist for a topic session presented by a host`() {
        val session =
            scrapeOne(
                title = "The music of John Cage: chance and indeterminate composition, presented by Jordan Elias",
                category = "listening session"
            )

        session.eventType shouldBe EventType.OTHER.name
        session.artists.shouldBeEmpty()
    }

    // Event of 2027-01-09: the guests bring the songs.
    @Test
    fun `scrape mints no artist for the Listening Club, and keeps a guest whose name only opens with it`() {
        scrapeOne(title = "Listening Club", category = "listening session").artists.shouldBeEmpty()
        scrapeOne(title = "Listening Clubbers", category = "listening session").artists.shouldNotBeEmpty()
    }

    // Event 22262: the house's own night, billed under the category `special`.
    @Test
    fun `scrape bills no act on a special night and types it from its title`() {
        scrapeOne(title = "migas anniversary party", category = "special").run {
            artists.shouldBeEmpty()
            eventType shouldBe EventType.PARTY.name
        }
        scrapeOne(title = "Winter Gathering", category = "special").eventType shouldBe EventType.OTHER.name
    }

    @Test
    fun `scrape keeps billing a guest session named for its guest`() {
        scrapeOne(title = "modú", category = "listening session").artists shouldContainExactly
            listOf(ScrapedArtist(name = "modú", role = ArtistRole.DJ, titleDerived = true))
    }

    @Test
    fun `scrape marks an event free when its description states no entrance fee`() {
        scrapeOne(description = "There is no entrance fee. We do not take reservations. We open at 19:00.").free shouldBe true
    }

    @Test
    fun `scrape reads the lazy-loaded image rather than the inline svg placeholder`() {
        // Every img's src is a data URI until the theme's lazy-loader swaps in data-src.
        events.forEach { it.imageUrl!! shouldStartWith "https://migas.berlin/wp-content/uploads/" }
    }

    @Test
    fun `scrape leaves the fields migas never publishes empty`() {
        val night = event("Zahra")

        night.genre.shouldBeNull()
        night.doorsTime.shouldBeNull()
        night.ticketUrl.shouldBeNull()
        night.pricePresale.shouldBeNull()
        night.priceBoxOffice.shouldBeNull()
        night.priceNote.shouldBeNull()
        night.subtitle.shouldBeNull()
        night.soldOut shouldBe false
        night.free shouldBe false
    }

    @Test
    fun `scrape orders events as the page lists them, all dated and titled`() {
        events.map { it.eventDate } shouldContainExactly
            listOf(5, 6, 7, 12, 14, 15, 19, 21, 22, 26).map { LocalDate.of(2026, 8, it) }
        events.forEach { it.title.isNotBlank() shouldBe true }
    }

    @Test
    fun `scrape prefixes every sourceId with the migas source and the permalink slug`() {
        events.forEach {
            it.sourceId shouldStartWith "migas:"
            it.sourceId.removePrefix("migas:").isNotBlank() shouldBe true
            it.sourceUrl shouldStartWith "https://migas.berlin/event/"
        }
    }

    @Test
    fun `scrape returns nothing for a page with no events list`() {
        scraper.scrape(Jsoup.parse("<html><body><main></main></body></html>", baseUrl)).shouldBeEmpty()
    }

    @Test
    fun `scrape skips an event whose popup is missing`() {
        val html =
            """
            <div class="events-list">
              <a href="#" data-target="#popup-1" class="event-item floating-media">
                <h5 class="event-item-title"><span>Ghost</span></h5>
              </a>
            </div>
            """.trimIndent()

        scraper.scrape(Jsoup.parse(html, baseUrl)).shouldBeEmpty()
    }

    @Test
    fun `scrape skips an event with no share permalink so sourceIds stay stable`() {
        // Re-keying onto a second identity scheme would duplicate the whole programme on upsert.
        scraper.scrape(Jsoup.parse(popupFixture(shareButton = ""), baseUrl)).shouldBeEmpty()
    }

    @Test
    fun `scrape skips an event with an unparseable start date`() {
        scraper.scrape(Jsoup.parse(popupFixture(startDate = "tba"), baseUrl)).shouldBeEmpty()
    }

    @Test
    fun `scrape falls back to the shared iso helpers for an offset-less start date`() {
        val parsed = scraper.scrape(Jsoup.parse(popupFixture(startDate = "2026-09-01T21:30"), baseUrl))

        parsed shouldHaveSize 1
        parsed.first().eventDate shouldBe LocalDate.of(2026, 9, 1)
        parsed.first().startTime shouldBe LocalTime.of(21, 30)
    }

    @Test
    fun `scrape keeps a date-only start date and leaves the time unset`() {
        val parsed = scraper.scrape(Jsoup.parse(popupFixture(startDate = "2026-09-01"), baseUrl))

        parsed shouldHaveSize 1
        parsed.first().eventDate shouldBe LocalDate.of(2026, 9, 1)
        parsed.first().startTime.shouldBeNull()
    }

    private fun scrapeOne(
        title: String = "Probe",
        category: String = "playing",
        description: String = ""
    ): ScrapedEvent =
        scraper
            .scrape(Jsoup.parse(popupFixture(title = title, category = category, description = description), baseUrl))
            .single()

    /** A minimal anchor + modal pair mirroring the theme's markup, with the varying bits injected. */
    private fun popupFixture(
        startDate: String = "2026-09-01T20:00:00+02:00",
        shareButton: String = """<button data-target="share" data-url="https://migas.berlin/event/probe/"></button>""",
        title: String = "Probe",
        category: String = "playing",
        description: String = ""
    ): String =
        """
        <div class="events-list">
          <a href="#" data-target="#popup-1" class="event-item floating-media">
            <h5 class="event-item-title"><span>$title</span></h5>
            <div class="event-item-category"><span>$category</span></div>
          </a>
          <div id="popup-1" class="event-popup">
            <div class="event-popup-body">
              <div class="event-popup-content">
                <div class="wysiwyg"><p>$description</p></div>
                <ul class="nav nav-inline">
                  <li><button data-target="add-to-calendar" data-start-date="$startDate"></button></li>
                  <li>$shareButton</li>
                </ul>
              </div>
            </div>
          </div>
        </div>
        """.trimIndent()
}
