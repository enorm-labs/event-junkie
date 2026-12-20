package de.norm.events.scraper.kater

import de.norm.events.event.ArtistRole
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import java.time.Clock
import java.time.Instant
import java.time.ZoneId

private const val KATER_URL = "https://www.katerclub.de/"

/** One night with one floor, `HOPPER`, whose line-up is [lines]. */
internal fun floorNight(lines: String) =
    Jsoup.parse(
        """
        <article class="post-1980 event type-event" id="event-1980">
            <header class="entry-header"><h2 class="toggle-article">
                <span class="date-header">04.12.</span><span class="date-title">Kater x 30 Years of Moodmusic</span>
            </h2></header>
            <div class="entry-summary">
                <p>Fr. 04.12 23:00 — Sa. 05.12 10:00</p>
                <p>__________________<br />
                HOPPER</p>
                <p>$lines</p>
            </div>
        </article>
        """.trimIndent(),
        KATER_URL
    )

/** How [KaterOverviewPageScraper] cuts one line of a floor into acts: at a comma, at a `b2b`, and never inside a known duo. */
class KaterSlotTest {
    private val scraper = KaterOverviewPageScraper(Clock.fixed(Instant.parse("2026-08-01T10:00:00Z"), ZoneId.of("Europe/Berlin")))

    // Event 7711 billed the artist `feelx, Wewerka` (#5992); the homepage on 2026-12-04.
    @Test
    fun `bills each DJ of a comma-joined slot at the slot's time`() {
        val artists = scraper.scrape(floorNight("00:00 feelx, Wewerka<br />02:00 Sasse"), KATER_URL).single().artists

        artists shouldContainExactly
            listOf(
                ScrapedArtist("feelx", ArtistRole.DJ, "HOPPER", setStart = Instant.parse("2026-12-04T23:00:00Z")),
                ScrapedArtist("Wewerka", ArtistRole.DJ, "HOPPER", setStart = Instant.parse("2026-12-04T23:00:00Z")),
                ScrapedArtist("Sasse", ArtistRole.DJ, "HOPPER", setStart = Instant.parse("2026-12-05T01:00:00Z"))
            )
    }

    @ParameterizedTest
    @CsvSource(
        delimiter = '|',
        value = [
            // A comma in a bracket is the act's own note, and a known act keeps its comma.
            "Clark Kent (deep house, nyc disco) | Clark Kent",
            "Kitty, Daisy & Lewis | Kitty, Daisy & Lewis",
            // A live mark that ends the line covers the acts before the comma too.
            "feelx, Wewerka [LIVE] | feelx;Wewerka",
            "feelx b2b Jepe, Wewerka | feelx;Jepe;Wewerka"
        ]
    )
    fun `splits a slot at a comma between two acts only`(
        line: String,
        expected: String
    ) {
        val artists = scraper.scrape(floorNight(line), KATER_URL).single().artists

        artists.map { it.name } shouldContainExactly expected.split(';')
        artists.map { it.role }.distinct() shouldContainExactly listOf(if ("[LIVE]" in line) ArtistRole.LIVE else ArtistRole.DJ)
    }

    @ParameterizedTest
    @CsvSource(
        delimiter = '|',
        value = [
            "1952 | Melbo & Falke",
            "2009 | Crille & Tamalt",
            "2014 | Shuray & Walle"
        ]
    )
    fun `bills a duo that performs under its joint name as one act`(
        postId: String,
        duo: String
    ) {
        val december = KaterOverviewPageScraper(Clock.fixed(Instant.parse("2026-12-17T10:00:00Z"), ZoneId.of("Europe/Berlin")))
        val night =
            december
                .scrape(fixtureDocument("kater/kater-overview-cinema.html", KATER_URL), KATER_URL)
                .first { it.sourceId == "kater:$postId" }

        val names = night.artists.map { it.name }
        names.filter { it == duo } shouldHaveSize 1
        names.filter { it in duo.split(" & ") }.shouldBeEmpty()
    }

    @ParameterizedTest
    @CsvSource(
        delimiter = '|',
        value = [
            "Adri Tüde & The Bille | Adri Tüde & The Bille",
            "Frieder b2b SD | Frieder;SD",
            "Shuray & Walle b2b Naomi | Shuray & Walle;Naomi",
            // A pair no source confirms as a duo is two DJs.
            "MIMIZAN & Gina Sabatini | MIMIZAN;Gina Sabatini"
        ]
    )
    fun `splits a slot at a b2b and between two separate DJs`(
        line: String,
        expected: String
    ) {
        val artists = scraper.scrape(floorNight(line), KATER_URL).single().artists

        artists.map { it.name } shouldContainExactly expected.split(';')
    }

    // Event 19963 (Kater post 2019) billed `Sophunky &`; the homepage on 2026-12-20 (#6986).
    @Test
    fun `drops the ampersand a b2b line ends in`() {
        val line = "Laura Lore b2b Annergy b2b Juicy B b2b Sofia Clonn b2b Sophunky &amp;"

        val artists = scraper.scrape(floorNight(line), KATER_URL).single().artists

        artists.map { it.name } shouldContainExactly listOf("Laura Lore", "Annergy", "Juicy B", "Sofia Clonn", "Sophunky")
    }
}
