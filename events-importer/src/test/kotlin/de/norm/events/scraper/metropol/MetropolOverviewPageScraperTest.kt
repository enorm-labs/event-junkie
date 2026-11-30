package de.norm.events.scraper.metropol

import de.norm.events.event.ArtistRole
import de.norm.events.event.EventStatus
import de.norm.events.event.EventType
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldStartWith
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.LocalTime

/**
 * Unit tests for [MetropolOverviewPageScraper].
 *
 * Parses a static snapshot of Metropol's `/events/` listing (2026-11-30) for deterministic,
 * offline-safe testing without HTTP fetching.
 */
class MetropolOverviewPageScraperTest {
    private val scraper = MetropolOverviewPageScraper()
    private val baseUrl = "https://metropol-berlin.de/events/"

    private val events: List<ScrapedEvent> by lazy {
        scraper.scrape(fixtureDocument("metropol/metropol-overview.html", baseUrl), baseUrl)
    }

    private fun event(slug: String): ScrapedEvent = events.first { it.sourceId == "metropol:$slug" }

    @Test
    fun `discovers every event row on the listing but the boxing night`() {
        events shouldHaveSize 41
        events.map { it.sourceId } shouldNotContain "metropol:2026-12-11-playground-boxing-18-rising-stars"
    }

    @Test
    fun `maps a fully populated row`() {
        val zebrahead = event("2026-12-10-zebrahead")
        zebrahead.title shouldBe "zebrahead"
        zebrahead.eventType shouldBe EventType.CONCERT.name
        zebrahead.eventDate shouldBe LocalDate.of(2026, 12, 10)
        zebrahead.startTime shouldBe LocalTime.of(20, 0)
        zebrahead.sourceUrl shouldBe "https://metropol-berlin.de/event/2026-12-10-zebrahead/"
        zebrahead.status shouldBe EventStatus.SCHEDULED.name
        zebrahead.subtitle shouldBe "SPECIAL GUESTS: Punkrock Factory"
        zebrahead.ticketUrl!! shouldStartWith "https://www.eventim.de/noapp/event/zebrahead-"
    }

    @Test
    fun `carries no doors time, which only the detail page lists`() {
        events.forEach { it.doorsTime.shouldBeNull() }
    }

    @Test
    fun `builds the headliner and the plus-joined support acts`() {
        val whitechapel = event("2027-02-20-whitechapel")
        whitechapel.artists.map { it.name } shouldBe listOf("Whitechapel", "SYLOSIS", "200 STAB WOUNDS", "TRIBAL GAZE")
        whitechapel.artists.map { it.role } shouldBe listOf(ArtistRole.HEADLINER, ArtistRole.SUPPORT, ArtistRole.SUPPORT, ArtistRole.SUPPORT)
    }

    @Test
    fun `drops the label the venue prints in front of its support act`() {
        event("2026-12-10-zebrahead").artists.map { it.name } shouldBe listOf("zebrahead", "Punkrock Factory")
    }

    @Test
    fun `mints the title as the headliner for a support-less concert`() {
        event("2026-12-07-blondshell").artists.map { it.name } shouldBe listOf("Blondshell")
    }

    @Test
    fun `mints no act from the title of a festival or an untyped row, as event 14867`() {
        buildMetropolArtists("Berlin Bowie Fest 2027", null, EventType.FESTIVAL.name).shouldBeEmpty()
        buildMetropolArtists("NACKT-SCHLAGER-BALL", null, EventType.OTHER.name).shouldBeEmpty()
        buildMetropolArtists("NACKT-SCHLAGER-BALL", null, null).shouldBeEmpty()
        buildMetropolArtists("The Pineapple Thief", null, EventType.CONCERT.name).map { it.name } shouldBe listOf("The Pineapple Thief")
    }

    @Test
    fun `types a party night and derives no artists from its name`() {
        val party = event("2027-01-16-zsongo-x-close-friends")
        party.eventType shouldBe EventType.PARTY.name
        party.artists.shouldBeEmpty()
        party.startTime shouldBe LocalTime.of(23, 0)
        event("2027-01-29-abomination").eventType shouldBe EventType.PARTY.name
    }

    @Test
    fun `types an uncategorised Fest a festival, and any other uncategorised row a concert`() {
        event("2027-01-08-berlin-bowie-fest-2027").eventType shouldBe EventType.FESTIVAL.name
        event("2027-02-05-spite-emmure").eventType shouldBe EventType.CONCERT.name
    }

    @Test
    fun `leaves a move or postponement badge to the detail page, which says which end the row is`() {
        // SPITE / EMMURE moved in, ADÈLA moved out, and the two Verschoben rows are the new dates.
        listOf("2027-02-05-spite-emmure", "2027-02-02-adela", "2027-09-10-kolja-goldstein", "2027-10-17-kovacs").forEach {
            event(it).status shouldBe EventStatus.SCHEDULED.name
        }
    }

    @Test
    fun `parses the whole programme into future dates in listing order`() {
        events.first().eventDate shouldBe LocalDate.of(2026, 12, 2)
        events.last().eventDate shouldBe LocalDate.of(2027, 12, 18)
        events.map { it.eventDate } shouldBe events.map { it.eventDate }.sorted()
    }

    @Test
    fun `publishes no prices or sold-out state`() {
        events.forEach {
            it.pricePresale.shouldBeNull()
            it.priceBoxOffice.shouldBeNull()
            it.soldOut shouldBe false
        }
    }

    /** One `li.ev` row as the theme renders it. */
    private fun row(
        slug: String,
        title: String,
        cats: String,
        badge: String = ""
    ) = """
        <li class="ev is-scheduled" data-cats="$cats">
          <time class="ev__date" datetime="${slug.take(10)}T20:00:00+01:00"></time>
          <div class="ev__main"><h3 class="ev__title"><a class="ev__link" href="https://metropol-berlin.de/event/$slug/">$title</a></h3></div>
          <div class="ev__meta">$badge<span class="ev__cat">${cats.replaceFirstChar { it.uppercase() }}</span><span class="ev__time">20:00</span></div>
        </li>
        """.trimIndent()

    @Test
    fun `marks a cancelled show from its badge`() {
        val document = Jsoup.parse("<ol>${row("2027-03-01-x", "X", "konzert", "<span class=\"ev__badge\">Abgesagt</span>")}</ol>", baseUrl)
        scraper.scrape(document, baseUrl).single().status shouldBe EventStatus.CANCELLED.name
    }

    @Test
    fun `strips the relocation prefix and marks a show that moved out of the house`() {
        val document = Jsoup.parse("<ol>${row("2027-03-01-brkn", "Verlegt ins Bi Nuu – BRKN", "konzert")}</ol>", baseUrl)
        val brkn = scraper.scrape(document, baseUrl).single()
        brkn.title shouldBe "BRKN"
        brkn.status shouldBe EventStatus.RELOCATED.name
        brkn.artists.map { it.name } shouldBe listOf("BRKN")
    }

    @Test
    fun `returns an empty list for a page without an event list`() {
        val document = Jsoup.parse("<html><body><main></main></body></html>", baseUrl)
        scraper.scrape(document, baseUrl).shouldBeEmpty()
    }
}
