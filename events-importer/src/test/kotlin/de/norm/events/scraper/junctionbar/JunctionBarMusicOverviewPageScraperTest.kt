package de.norm.events.scraper.junctionbar

import de.norm.events.event.ArtistRole
import de.norm.events.event.EventType
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.LocalTime

/**
 * Parses the saved July 2026 monthly program snapshot. The year comes from the page URL's
 * `07_2026` month folder, so no clock is needed — dates are fully deterministic.
 */
class JunctionBarMusicOverviewPageScraperTest {
    private val baseUrl = "https://www.junction-bar.de/program/07_2026/07_26.html"
    private val scraper = JunctionBarMusicOverviewPageScraper()

    private val julyHtml = "junctionbar/junctionbar-music-07_2026.html"
    private val octoberHtml = "junctionbar/junctionbar-music-10_2026.html"
    private val novemberUrl = "https://www.junction-bar.de/program/11_2026/11_26.html"

    private val events by lazy { scraper.scrape(fixtureDocument(julyHtml, baseUrl), baseUrl) }

    @Test
    fun `parses every dated night and skips the PRIVAT PARTY nights`() {
        // 10 dated nights; the two "PRIVAT PARTY" nights (4.7, 11.7) carry no real band and are dropped.
        events shouldHaveSize 8
    }

    @Test
    fun `extracts all fields of a single-act concert`() {
        val event = events.first { it.eventDate == LocalDate.of(2026, 7, 3) }

        event.title shouldBe "Funkverband"
        event.eventType shouldBe EventType.CONCERT.name
        event.eventDate shouldBe LocalDate.of(2026, 7, 3)
        // 3 July 2026 is a Friday → weekend showtime 22:00.
        event.startTime shouldBe LocalTime.of(22, 0)
        event.genre shouldBe "funk"
        event.imageUrl shouldBe "https://www.junction-bar.de/program/11_25/Funkverband.square.jpg"
        event.sourceUrl shouldBe baseUrl
        event.ticketUrl shouldBe "https://junction-bar-shop.de/funkverband.html"
        // The ticket-shop page slug is the stable canonical identity.
        event.sourceId shouldBe "junction_bar:funkverband"
        event.description!! shouldContain "Funkverband ist richtig gut"
        event.artists shouldContainExactly listOf(ScrapedArtist(name = "Funkverband", role = ArtistRole.HEADLINER))
    }

    @Test
    fun `combines co-billed acts and reads an explicit showtime override`() {
        val event = events.first { it.eventDate == LocalDate.of(2026, 7, 23) }

        // "three acts tonight" → all three acts co-billed as headliners.
        event.title shouldBe "JUAKALI + fragFrank! + Icarus Burns"
        event.artists shouldContainExactly
            listOf(
                ScrapedArtist(name = "JUAKALI", role = ArtistRole.HEADLINER),
                ScrapedArtist(name = "fragFrank!", role = ArtistRole.HEADLINER),
                ScrapedArtist(name = "Icarus Burns", role = ArtistRole.HEADLINER)
            )
        // The date bar carries an explicit "---- 20:30 ----" override, winning over the weekday default.
        event.startTime shouldBe LocalTime.of(20, 30)
        // The "three acts tonight" marker is not a genre; the first band's style tag is used instead.
        event.genre shouldBe "Alternative/Punk"
        event.ticketUrl shouldBe "https://junction-bar-shop.de/juakali-fragFrank-icarus-burns.html"
    }

    @Test
    fun `uses the weekday default showtime and a band style tag for a two-act Thursday`() {
        val event = events.first { it.eventDate == LocalDate.of(2026, 7, 9) }

        event.title shouldBe "How to make Friends + teenweek"
        // 9 July 2026 is a Thursday → weekday showtime 21:00.
        event.startTime shouldBe LocalTime.of(21, 0)
        event.genre shouldBe "Indie Pop"
    }

    @Test
    fun `falls back to a synthesized sourceId and null genre when a night has no ticket link or style tag`() {
        val event = events.first { it.eventDate == LocalDate.of(2026, 7, 31) }

        event.title shouldBe "Go(ø)d Trip + Yung Street"
        event.genre.shouldBeNull()
        event.ticketUrl shouldBe "https://junction-bar-shop.de/good-trip-yung-street.html"
    }

    @Test
    fun `returns no events for a URL without a month folder`() {
        scraper.scrape(fixtureDocument(julyHtml, baseUrl), "https://www.junction-bar.de/index.html").shouldBeEmpty()
    }

    @Test
    fun `returns no events for a page without a program`() {
        val emptyDoc = Jsoup.parse("<html><body><p>Baustelle</p></body></html>", baseUrl)
        scraper.scrape(emptyDoc, baseUrl).shouldBeEmpty()
    }

    @Test
    fun `drops a format phrase from the act and keeps the billing as the title`() {
        // October 2026 page: `LA RONY <span>acoustic set</span> <span>Soul, Rnb, Pop</span>` (#2208).
        val octoberUrl = "https://www.junction-bar.de/program/10_2026/10_26.html"
        val october = fixtureDocument(octoberHtml, octoberUrl)
        val night = scraper.scrape(october, octoberUrl).single { it.eventDate == LocalDate.of(2026, 10, 1) }

        // The second act's block carries `.Stil12221`, not `.Stil1222` (#2267).
        night.title shouldBe "LA RONY acoustic set + LUX"
        night.artists shouldContainExactly
            listOf(ScrapedArtist(name = "LA RONY", role = ArtistRole.HEADLINER), ScrapedArtist(name = "LUX", role = ArtistRole.HEADLINER))
    }

    @Test
    fun `bills the photographed band where the heading names the night`() {
        val octoberUrl = "https://www.junction-bar.de/program/10_2026/10_26.html"
        val october = fixtureDocument(octoberHtml, octoberUrl)
        val friday = scraper.scrape(october, octoberUrl).single { it.eventDate == LocalDate.of(2026, 10, 2) }

        // "Tag der Gelben Einheit" is the night; the photo and the bio name the band, Yellow Snow (#2267).
        friday.title shouldBe "Tag der Gelben Einheit + sunflowerstarfish"
        friday.artists shouldContainExactly
            listOf(ScrapedArtist(name = "Yellow Snow", role = ArtistRole.HEADLINER), ScrapedArtist(name = "sunflowerstarfish", role = ArtistRole.HEADLINER))
    }

    @Test
    fun `leaves the headings of a translation in another script out of the title`() {
        val octoberUrl = "https://www.junction-bar.de/program/10_2026/10_26.html"
        val october = fixtureDocument(octoberHtml, octoberUrl)
        val night = scraper.scrape(october, octoberUrl).single { it.eventDate == LocalDate.of(2026, 10, 16) }

        // The night repeats its billing in Chinese, with headings of its own: `（叫我克里斯）携格律之习`, `驻场助演` (#3301).
        night.title shouldBe "Call me Chris + Groovy Habit"
        night.artists shouldContainExactly
            listOf(ScrapedArtist(name = "Call me Chris", role = ArtistRole.HEADLINER), ScrapedArtist(name = "Groovy Habit", role = ArtistRole.HEADLINER))
    }

    @Test
    fun `keeps every heading of a night billed only in another script`() {
        val url = "https://www.junction-bar.de/program/10_2026/10_26.html"
        val page =
            Jsoup.parse(
                """
                <div class="gridContainer">
                  <div><table><tr><td><strong class="datum">Fr 16.10.</strong></td></tr></table></div>
                  <div><p class="Stil1222">格律之习</p><p class="text">开场由格律之习担当。</p></div>
                </div>
                """.trimIndent(),
                url
            )

        scraper.scrape(page, url).single().title shouldBe "格律之习"
    }

    @Test
    fun `keeps the heading when the photo alt has no colon and the bio does not spell the photo name`() {
        val novemberUrl = "https://www.junction-bar.de/program/11_2026/11_26.html"
        val november = fixtureDocument("junctionbar/junctionbar-music-11_2026.html", novemberUrl)
        val night = scraper.scrape(november, novemberUrl).single { it.eventDate == LocalDate.of(2026, 11, 19) }

        // The alt reads "Bandfoto Ray's Al-Aassad", a line break, then the poster description; the bio spells the heading (#3279).
        night.title shouldBe "Ra'as ul-Assad"
        night.artists shouldContainExactly listOf(ScrapedArtist(name = "Ra'as ul-Assad", role = ArtistRole.HEADLINER))
    }

    @Test
    fun `drops an unnamed-guests tail from the act and keeps the billing as the title`() {
        val url = "https://www.junction-bar.de/program/12_2026/12_26.html"
        val page =
            Jsoup.parse(
                """
                <div class="gridContainer">
                  <div><table><tr><td><strong class="datum">2.12. WEDNESDAY</strong></td></tr></table></div>
                  <div><p class="Stil12221">KARL RICH &amp; special guests</p><p class="text">Das neue Tape von KARL RICH.</p></div>
                  <div><table><tr><td><strong class="datum">3.12. THURSDAY</strong></td></tr></table></div>
                  <div><p class="Stil1222">Mia und Gäste</p></div>
                  <div><table><tr><td><strong class="datum">4.12. FRIDAY</strong></td></tr></table></div>
                  <div><p class="Stil1222">The Guests</p></div>
                </div>
                """.trimIndent(),
                url
            )
        val nights = scraper.scrape(page, url)

        // The guests are not named, so the night bills one act (#4885).
        nights[0].title shouldBe "KARL RICH & special guests"
        nights.map { it.artists.single().name } shouldContainExactly listOf("KARL RICH", "Mia", "The Guests")
    }

    @Test
    fun `reads the date bar genre from a span as well as a strong`() {
        val decemberUrl = "https://www.junction-bar.de/program/12_2026/12_26.html"
        val nights = scraper.scrape(fixtureDocument("junctionbar/junctionbar-music-12_2026.html", decemberUrl), decemberUrl).associateBy { it.eventDate }

        // `<span class="musikstil">` on 19.12 and 29.12 (#7587); `<strong class="musikstil">` on 11.12.
        nights.getValue(LocalDate.of(2026, 12, 29)).genre shouldBe "Country, Folk & Rock'n'Roll"
        nights.getValue(LocalDate.of(2026, 12, 19)).genre shouldBe "Soul, Funk, pop"
        nights.getValue(LocalDate.of(2026, 12, 11)).genre shouldBe "funk"
        // A "tWO acts tonight" marker is still no genre: the first band's style tag is.
        nights.getValue(LocalDate.of(2026, 12, 17)).genre shouldBe "Jazz, Fusion, freie Improvisation, Pop"
    }

    @Test
    fun `skips an acts-tonight marker beside a date bar genre and keeps a long genre whole`() {
        val longGenre = "Psychedelic Rock, Krautrock, Space Rock, Stoner Rock, Desert Rock, Doom, Shoegaze, Post-Rock & Garage"
        val nights =
            scraper.scrape(
                Jsoup.parse(
                    """
                    <div class="gridContainer">
                      <div><table><tr><td><strong class="datum">1.12. TUESDAY <strong class="musikstil">tWO acts tonight</strong><span class="musikstil">Blues</span></strong></td></tr></table></div>
                      <div><p class="Stil1222">Band A</p></div>
                      <div><table><tr><td><strong class="datum">2.12. WEDNESDAY <span class="musikstil">$longGenre</span></strong></td></tr></table></div>
                      <div><p class="Stil1222">Band B</p></div>
                      <div><table><tr><td><strong class="datum">3.12. THURSDAY <span class="musikstil">three acts tonight</span></strong></td></tr></table></div>
                      <div><p class="Stil1222">Band C<span class="two_bands_musikstil">Ska</span></p></div>
                      <div><table><tr><td><strong class="datum">6.12. SUNDAY <span class="two_bands_musikstil1">&nbsp;</span></strong></td></tr></table></div>
                      <div><p class="Stil1222">Band D</p></div>
                    </div>
                    """.trimIndent(),
                    "https://www.junction-bar.de/program/12_2026/12_26.html"
                ),
                "https://www.junction-bar.de/program/12_2026/12_26.html"
            )

        nights.map { it.genre } shouldContainExactly listOf("Blues", longGenre, "Ska", null)
    }

    @Test
    fun `takes the year a December date bar writes for a night of January`() {
        val decemberUrl = "https://www.junction-bar.de/program/12_2026/12_26.html"
        val nights = scraper.scrape(fixtureDocument("junctionbar/junctionbar-music-12_2026.html", decemberUrl), decemberUrl)

        // The last date bar reads `2.1.27 SATURDAY ---- 21:00 ----` (#7612).
        val soulSyndicate = nights.single { it.title == "SOUL SYNDICATE" }
        soulSyndicate.eventDate shouldBe LocalDate.of(2027, 1, 2)
        soulSyndicate.startTime shouldBe LocalTime.of(21, 0)
        nights.filter { it.eventDate.year != 2026 }.map { it.title } shouldContainExactly listOf("SOUL SYNDICATE")
    }

    @Test
    fun `rolls a year-less date of an earlier month into the next year and keeps the year of the page's month`() {
        val decemberUrl = "https://www.junction-bar.de/program/12_2026/12_26.html"
        val page =
            Jsoup.parse(
                """
                <div class="gridContainer">
                  <div><table><tr><td><strong class="datum">31.12. THURSDAY</strong></td></tr></table></div>
                  <div><p class="Stil1222">Band A</p></div>
                  <div><table><tr><td><strong class="datum">2.1. SATURDAY</strong></td></tr></table></div>
                  <div><p class="Stil1222">Band B</p></div>
                  <div><table><tr><td><strong class="datum">8.1.2027 FRIDAY</strong></td></tr></table></div>
                  <div><p class="Stil1222">Band C</p></div>
                </div>
                """.trimIndent(),
                decemberUrl
            )

        scraper.scrape(page, decemberUrl).map { it.eventDate } shouldContainExactly
            listOf(LocalDate.of(2026, 12, 31), LocalDate.of(2027, 1, 2), LocalDate.of(2027, 1, 8))
    }

    @Test
    fun `gives the SHOWTIMES doors to a weekday default night only`() {
        val nights = scraper.scrape(novemberWithWeekendBandsAndOwnClock(), novemberUrl).associateBy { it.eventDate }

        // The header reads `doors open 20:30 showtime 21:00` (#6370).
        nights.getValue(LocalDate.of(2026, 11, 19)).let {
            it.startTime shouldBe LocalTime.of(21, 0)
            it.doorsTime shouldBe LocalTime.of(20, 30)
        }
        // A weekday with a clock of its own, and a Friday with one: the page prints no doors for them.
        nights.getValue(LocalDate.of(2026, 11, 26)).let {
            it.startTime shouldBe LocalTime.of(22, 0)
            it.doorsTime.shouldBeNull()
        }
        nights.getValue(LocalDate.of(2026, 11, 13)).doorsTime.shouldBeNull()
        // The Friday and Saturday defaults: 22:00, and no doors.
        listOf(LocalDate.of(2026, 11, 27), LocalDate.of(2026, 11, 28)).forEach { date ->
            nights.getValue(date).startTime shouldBe LocalTime.of(22, 0)
            nights.getValue(date).doorsTime.shouldBeNull()
        }
    }

    @Test
    fun `keeps the default showtimes and gives no doors without a SHOWTIMES header`() {
        val page = novemberWithWeekendBandsAndOwnClock().also { it.selectFirst("div:containsOwn(SHOWTIMES)")!!.remove() }
        val nights = scraper.scrape(page, novemberUrl).associateBy { it.eventDate }

        nights.getValue(LocalDate.of(2026, 11, 19)).startTime shouldBe LocalTime.of(21, 0)
        nights.getValue(LocalDate.of(2026, 11, 27)).startTime shouldBe LocalTime.of(22, 0)
        nights.values.map { it.doorsTime }.distinct() shouldContainExactly listOf(null)
    }

    @Test
    fun `gives no doors when the SHOWTIMES header names another showtime or none`() {
        // July's header reads `SUN-THU 21:00 FRI & SAT 22:00`, with no doors.
        events.map { it.doorsTime }.distinct() shouldContainExactly listOf(null)

        val page = novemberWithWeekendBandsAndOwnClock()
        page.selectFirst("div:containsOwn(SHOWTIMES)")!!.html("SHOWTIMES<br>doors open 19:30<br>showtime 20:00")
        scraper.scrape(page, novemberUrl).map { it.doorsTime }.distinct() shouldContainExactly listOf(null)
    }

    /**
     * The November page, with a band on the Friday 27.11 and the Saturday 28.11 in place of their private parties, and a clock of
     * its own on the Thursday 26.11: the saved page has no billed weekend default and no weekday with its own clock.
     */
    private fun novemberWithWeekendBandsAndOwnClock() =
        fixtureDocument("junctionbar/junctionbar-music-11_2026.html", novemberUrl).also { page ->
            fun dateBar(date: String) = page.select("strong.datum").first { it.ownText().trim().startsWith(date) }.closest("div")!!
            listOf("27.11." to "Friday Band", "28.11." to "Saturday Band").forEach { (date, band) ->
                dateBar(date).nextElementSibling()!!.html("""<p class="Stil1222">$band</p>""")
            }
            dateBar("26.11.").selectFirst("td")!!.append("""<strong class="datum">---- 22:00 ----</strong>""")
        }
}
