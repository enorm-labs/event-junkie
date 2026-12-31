package de.norm.events.scraper.leopoldbloom

import de.norm.events.event.ArtistRole
import de.norm.events.event.EventType
import de.norm.events.scraper.ScrapeFailureReason
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.fixtureDocument
import de.norm.events.scraper.scrapeFailureReason
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.time.LocalDate

/** Unit tests for [LeopoldBloomOverviewPageScraper], against a saved copy of the real one-pager. */
class LeopoldBloomOverviewPageScraperTest {
    private val scraper = LeopoldBloomOverviewPageScraper()
    private val baseUrl = "https://leopoldbloom.berlin/"

    private val events: List<ScrapedEvent> by lazy {
        scraper.scrape(fixtureDocument("leopoldbloom/leopoldbloom-overview.html", baseUrl), baseUrl)
    }

    private fun on(date: LocalDate) = events.single { it.eventDate == date }

    private fun section(vararg lines: String) =
        Jsoup.parse(
            """<section><div class="content"><header><h2>Concerts</h2>${lines.joinToString("") { "<p>$it</p>" }}</header></div></section>""",
            baseUrl
        )

    @Test
    fun `scrape reads every dated line, past ones included`() {
        events shouldHaveSize 15
        events.first().eventDate shouldBe LocalDate.of(2026, 10, 18)
        events.last().eventDate shouldBe LocalDate.of(2027, 1, 26)
    }

    @Test
    fun `a full line gives the act, the genre tail and the Eventim Light link`() {
        val night = on(LocalDate.of(2027, 1, 11))
        night.title shouldBe "Heinrich Köbberling Trio"
        night.eventType shouldBe EventType.CONCERT.name
        night.genre shouldBe "neo bop, post bop"
        night.ticketUrl shouldBe "https://www.eventim-light.com/de/a/6ab5284ab7344a6e5c928c64/e/6b31986820a9a39f70e3e22b"
        night.sourceUrl shouldBe baseUrl
        night.sourceId shouldBe "leopold_bloom:2027-01-11-heinrich-kobberling-trio"
        night.startTime.shouldBeNull()
        night.artists shouldContainExactly listOf(ScrapedArtist(name = "Heinrich Köbberling Trio", role = ArtistRole.HEADLINER, titleDerived = true))
    }

    @Test
    fun `a line naming two days gives one night per day`() {
        events.filter { it.title == "Charly Hunter / Ella Feingold trio" }.map { it.eventDate } shouldContainExactly
            listOf(LocalDate.of(2026, 10, 18), LocalDate.of(2026, 10, 19))
    }

    @Test
    fun `a repeated year is read once, and the day of a run stays in the title but not in the act`() {
        val night = on(LocalDate.of(2026, 12, 19))
        night.title shouldBe "Rudy Redl Trio: The Gospel Funk Experience – day 2"
        night.genre.shouldBeNull()
        night.artists.map { it.name } shouldContainExactly listOf("Rudy Redl Trio")
    }

    @Test
    fun `a special guest is the subtitle and the support act, without the instrument`() {
        val night = on(LocalDate.of(2026, 12, 9))
        night.title shouldBe "Bela Meinberg Trio"
        night.subtitle shouldBe "special guest: Davida Dayle (vocals)"
        night.artists.map { it.name to it.role } shouldContainExactly
            listOf("Bela Meinberg Trio" to ArtistRole.HEADLINER, "Davida Dayle" to ArtistRole.SUPPORT)
    }

    @Test
    fun `the Literatur Lounge open stage is a reading with no act`() {
        val night = on(LocalDate.of(2027, 1, 26))
        night.eventType shouldBe EventType.READING.name
        night.artists.shouldBeEmpty()
    }

    @Test
    fun `New Year's Eve is the night's name and bills no act`() {
        val night = on(LocalDate.of(2026, 12, 31))
        night.title shouldBe "New Years Eve Special"
        night.soldOut shouldBe false
        night.artists.shouldBeEmpty()
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            " – <i>Sold out | ausverkauft</i> ",
            " – Sold out",
            " – sold out",
            " – ausverkauft",
            " | ausverkauft",
            " – ausverkauft | Sold out",
            " (Sold out | ausverkauft)"
        ]
    )
    fun `a sold-out note changes only the sold-out flag, with or without a genre tail`(note: String) {
        listOf("New Years Eve Special", "Rudy Redl Trio: Gospel – day 2", "Ana Rocha – fado jazz, world music").forEach { bill ->
            val before = scraper.scrape(section("December 31 2026: $bill"), baseUrl).single()
            val after = scraper.scrape(section("December 31 2026: $bill$note"), baseUrl).single()
            before.soldOut shouldBe false
            after shouldBe before.copy(soldOut = true)
        }
    }

    @Test
    fun `a sold-out line that names two days marks both nights`() {
        val nights = scraper.scrape(section("October 18 | 19 2027: Real Trio – Sold out | ausverkauft"), baseUrl)
        nights.map { it.sourceId to it.soldOut } shouldContainExactly
            listOf("leopold_bloom:2027-10-18-real-trio" to true, "leopold_bloom:2027-10-19-real-trio" to true)
    }

    @Test
    fun `a title that holds the words keeps them`() {
        val night = scraper.scrape(section("March 4th 2027: Real Trio: Sold Out Tour"), baseUrl).single()
        night.title shouldBe "Real Trio: Sold Out Tour"
        night.soldOut shouldBe false
    }

    @Test
    fun `a line whose link the site commented out has no ticket link`() {
        on(LocalDate.of(2026, 12, 21)).ticketUrl.shouldBeNull()
    }

    @Test
    fun `an unclosed tag does not hand a later night's link to the line before it`() {
        // `<December 07 2026: …</p>` is a tag the browser shows nothing of, and it wraps the rest of the list.
        events.none { it.eventDate == LocalDate.of(2026, 12, 7) } shouldBe true
        on(LocalDate.of(2026, 12, 2)).ticketUrl.shouldBeNull()
        on(LocalDate.of(2026, 12, 31)).ticketUrl shouldBe "https://www.eventim-light.com/de/a/6ab5284ab7344a6e5c928c64/e/6b253a7920a9a39f70e3197b"
    }

    @Test
    fun `a line with an impossible date or no year is skipped, the others kept`() {
        val page = section("February 30 2027: Ghost Trio", "March 3: No Year Quartet", "March 4th 2027: Real Trio")
        scraper.scrape(page, baseUrl).map { it.title } shouldContainExactly listOf("Real Trio")
    }

    @Test
    fun `a page without the Concerts section fails the run and names the page`() {
        val page = Jsoup.parse("<html><head><title>Leopold Bloom Berlin</title></head><body><p>Contact</p></body></html>", baseUrl)
        val error = shouldThrow<IllegalStateException> { scraper.scrape(page, baseUrl) }
        error.message shouldContain "title 'Leopold Bloom Berlin'"
        scrapeFailureReason(error) shouldBe ScrapeFailureReason.PARSE
    }
}
