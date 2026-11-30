package de.norm.events.scraper.wildatheart

import de.norm.events.event.ArtistRole
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset

/**
 * Unit tests for [WildAtHeartOverviewPageScraper].
 *
 * Uses a fixed clock (2026-07-10, just before the fixture's first event) so weekday-based
 * year inference is deterministic (15 July 2026 = Wednesday) and every event counts as
 * upcoming. Parses the real `concerts.php` snapshot plus synthetic fragments for the
 * bandless and empty-page edge cases.
 */
class WildAtHeartOverviewPageScraperTest {
    private val baseUrl = "https://www.wildatheartberlin.de/concerts.php"
    private val clock: Clock = Clock.fixed(Instant.parse("2026-07-10T10:00:00Z"), ZoneOffset.UTC)
    private val scraper = WildAtHeartOverviewPageScraper(clock)

    private val programme = "wildatheart/wildatheart-concerts.html"

    @Test
    fun `parses every dated event row from the programme page`() {
        // 77 `<tr>` rows carry a `.datum` cell in the fixture.
        scraper.scrape(fixtureDocument(programme, baseUrl), baseUrl) shouldHaveSize 77
    }

    @Test
    fun `fully populates a representative concert with headliner and support`() {
        val event = scraper.scrape(fixtureDocument(programme, baseUrl), baseUrl).first { it.title == "Foxy" }

        // "Mi 15.07." with no year → 2026 (the year 15 July lands on a Wednesday nearest today).
        event.eventDate shouldBe LocalDate.of(2026, 7, 15)
        event.eventType shouldBe "CONCERT"
        event.genre shouldBe "Punk"
        event.sourceUrl shouldBe baseUrl
        event.sourceId shouldBe "wild_at_heart:2026-07-15-foxy"
        event.imageUrl shouldBe "https://www.wildatheartberlin.de/uploads/img/R1771964478Foxy.jpg"
        // No banner on this row → no subtitle, no ticket link, not free, and no start — only the house doors.
        event.subtitle.shouldBeNull()
        event.ticketUrl.shouldBeNull()
        event.startTime.shouldBeNull()
        event.doorsTime shouldBe LocalTime.of(20, 0)
        event.free shouldBe false

        event.artists shouldHaveSize 2
        event.artists[0].name shouldBe "Foxy"
        event.artists[0].role shouldBe ArtistRole.HEADLINER
        event.artists[1].name shouldBe "Flatfoot 56"
        event.artists[1].role shouldBe ArtistRole.SUPPORT
    }

    @Test
    fun `extracts ticket link and subtitle from a headline banner and a DJ from the lineup`() {
        val event = scraper.scrape(fixtureDocument(programme, baseUrl), baseUrl).first { it.title == "Zeit Driver" }

        event.eventDate shouldBe LocalDate.of(2026, 7, 17)
        event.genre shouldBe "Heavy Rock"
        // The banner supplies the subtitle; its embedded `Tickets:<url>` link is lifted out and stripped.
        event.subtitle shouldBe "Single Release Party"
        event.ticketUrl shouldBe "https://www.eventim-light.com/de/a/6a0205748da5f9f70d30f7e0"

        // Lineup: headliner, support act, then the aftershow DJ.
        event.artists.map { it.name to it.role } shouldBe
            listOf(
                "Zeit Driver" to ArtistRole.HEADLINER,
                "The Birch" to ArtistRole.SUPPORT,
                "DJ Lobotomy" to ArtistRole.DJ
            )
    }

    @Test
    fun `lifts a Tickets unter link out of the banner, with or without a colon`() {
        // The 14 October 2026 programme: Holy Mother says "Tickets unter: <url>", The Spitfires "Tickets unter <url>" (#3283).
        val octoberClock = Clock.fixed(Instant.parse("2026-10-14T10:00:00Z"), ZoneOffset.UTC)
        val events = WildAtHeartOverviewPageScraper(octoberClock).scrape(fixtureDocument("wildatheart/wildatheart-concerts-october.html", baseUrl), baseUrl)

        val holyMother = events.first { it.title == "Holy Mother" }
        holyMother.eventDate shouldBe LocalDate.of(2026, 11, 14)
        holyMother.ticketUrl shouldBe "https://www.eventim.de/eventseries/holy-mother-the-holy-storm-tour-2026-4050037/"
        // The banner was only the link, so nothing is left for a subtitle.
        holyMother.subtitle.shouldBeNull()

        val spitfires = events.first { it.title == "The Spitfires" }
        spitfires.eventDate shouldBe LocalDate.of(2026, 12, 4)
        spitfires.ticketUrl shouldBe "https://www.reservix.de/p/reservix/event/2571402"
        spitfires.subtitle shouldBe "Rudeboys Production presents"
    }

    @Test
    fun `lifts an Online link out of the banner as the ticket link`() {
        // Event 12047, the 15 November 2026 programme: "Tickets gibts im Coretex oder an der Abendkasse!", then "Online: <url>".
        val novemberClock = Clock.fixed(Instant.parse("2026-11-15T10:00:00Z"), ZoneOffset.UTC)
        val events = WildAtHeartOverviewPageScraper(novemberClock).scrape(fixtureDocument("wildatheart/wildatheart-concerts-november.html", baseUrl), baseUrl)

        val mess = events.single { it.title == "Mess" }
        mess.eventDate shouldBe LocalDate.of(2026, 11, 15)
        mess.ticketUrl shouldBe "https://coretexrecords.com/Mess-15112026"
        mess.subtitle shouldBe "Tickets gibts im Coretex oder an der Abendkasse!"
    }

    @Test
    fun `reads no ticket link from an Online word without a link`() {
        val row =
            """
            <table><tr>
              <td><span class="datum">So<br>15.11.</span></td>
              <td><p class="headlines">Online im Vorverkauf!</p><span class="band">"Mess"</span></td>
            </tr></table>
            """.trimIndent()
        val novemberClock = Clock.fixed(Instant.parse("2026-11-15T10:00:00Z"), ZoneOffset.UTC)

        WildAtHeartOverviewPageScraper(novemberClock)
            .scrape(Jsoup.parse(row, baseUrl), baseUrl)
            .single()
            .ticketUrl
            .shouldBeNull()
    }

    @Test
    fun `flags a Wild Wednesday free-entry night and starts it from the banner, which is no subtitle`() {
        val event = scraper.scrape(fixtureDocument(programme, baseUrl), baseUrl).first { it.title == "La Retraite de la Peur" }

        event.eventDate shouldBe LocalDate.of(2026, 9, 9)
        event.free shouldBe true
        event.startTime shouldBe LocalTime.of(21, 0)
        event.doorsTime.shouldBeNull()
        event.subtitle.shouldBeNull()
    }

    @Test
    fun `stores no Wild Wednesday banner as a subtitle, with or without its start`() {
        val events = scraper.scrape(fixtureDocument(programme, baseUrl), baseUrl)

        events.mapNotNull { it.subtitle }.filter { "WILD WEDNESDAY" in it.uppercase() }.shouldBeEmpty()
        events.mapNotNull { it.subtitle } shouldContain "Rebel DNA Tour 2026"
    }

    @Test
    fun `drops a plus-Guest support slot, keeping only the headliner`() {
        // "Bash Tru" (Fr 07.08.) lists an unannounced support as `+Guest` — a billing
        // placeholder, not a performer — so it is dropped; the headliner and aftershow DJ remain.
        val event = scraper.scrape(fixtureDocument(programme, baseUrl), baseUrl).first { it.title == "Bash Tru" }

        event.artists.map { it.name to it.role } shouldBe
            listOf(
                "Bash Tru" to ArtistRole.HEADLINER,
                "DJ Lobotomy" to ArtistRole.DJ
            )
    }

    @Test
    fun `treats a bandless banner row as a non-concert event with no headliner artist`() {
        // The flea-market row ("So 06.09.") has a `.headlines` banner but no `.band`.
        val html =
            """
            <html><body><table>
              <tr>
                <td><span class="datum">So<br>06.09.</span></td>
                <td>
                  <p class="headlines">Punk &amp; Rock`n`Roll Flohmarkt. Drinnen und Draussen ab 14 Uhr</p>
                </td>
                <td><p><img src="/uploads/img/flohmarkt.jpg"></p></td>
              </tr>
            </table></body></html>
            """.trimIndent()

        val event = scraper.scrape(Jsoup.parse(html, baseUrl), baseUrl).single()
        event.title shouldBe "Punk & Rock`n`Roll Flohmarkt. Drinnen und Draussen ab 14 Uhr"
        // "Flohmarkt" (contains "markt") is not a concert, and its title is an event name, not a performer.
        event.eventType shouldBe "OTHER"
        event.artists shouldHaveSize 0
        // The banner is the title, so it is not repeated as a subtitle.
        event.subtitle.shouldBeNull()
        // "ab 14 Uhr" is the only time the listing states for it (#1142).
        event.startTime shouldBe LocalTime.of(14, 0)
    }

    @Test
    fun `a bandless banner bills the DJ it names after mit`() {
        // Event 15994 named its DJ only in the banner, and had no lineup.
        val html =
            """
            <html><body><table>
              <tr>
                <td><span class="datum">Fr<br>01.01.</span></td>
                <td><p class="headlines">HANG-OVER BERLIN, die Party zum Nachgluehen mit DJ Leo Catrileo</p></td>
              </tr>
            </table></body></html>
            """.trimIndent()

        val event = scraper.scrape(Jsoup.parse(html, baseUrl), baseUrl).single()
        event.title shouldBe "HANG-OVER BERLIN, die Party zum Nachgluehen mit DJ Leo Catrileo"
        event.artists shouldBe listOf(ScrapedArtist(name = "DJ Leo Catrileo", role = ArtistRole.DJ))
    }

    // The 17.09 row is one sentence and nothing else: no band, no event behind it (#1493).
    @Test
    fun `stores a banner that announces a cancellation as a cancelled event`() {
        val html =
            """
            <html><body><table>
              <tr>
                <td><span class="datum">Do<br>17.09.</span></td>
                <td><p class="headlines">Da Konzert von Scarfold und Los Mierda faellt leider aus!</p></td>
              </tr>
            </table></body></html>
            """.trimIndent()

        val event = scraper.scrape(Jsoup.parse(html, baseUrl), baseUrl).single()
        event.title shouldBe "Da Konzert von Scarfold und Los Mierda faellt leider aus!"
        event.artists shouldHaveSize 0
        // The venue's own words stay the title; the status is read from them at the persistence boundary.
        val entity = event.toEventEntity(venueId = 1, venueSlug = "wild-at-heart", eventSourceId = 1)
        entity.status shouldBe "CANCELLED"
        entity.title shouldBe event.title
    }

    @Test
    fun `reads an ab-Uhr banner time and gives a row with no published time the house doors`() {
        // The 5 September 2026 programme: the flea market says "ab 14 Uhr"; Les Calcatoggios states no time at all.
        val autumnClock = Clock.fixed(Instant.parse("2026-09-04T10:00:00Z"), ZoneOffset.UTC)
        val events = WildAtHeartOverviewPageScraper(autumnClock).scrape(fixtureDocument("wildatheart/wildatheart-concerts-autumn.html", baseUrl), baseUrl)

        val fleaMarket = events.first { it.title.startsWith("Punk & Rock`n`Roll Flohmarkt") }
        fleaMarket.startTime shouldBe LocalTime.of(14, 0)
        fleaMarket.doorsTime.shouldBeNull()
        val calcatoggios = events.first { it.title == "Les Calcatoggios" }
        calcatoggios.startTime.shouldBeNull()
        calcatoggios.doorsTime shouldBe LocalTime.of(20, 0)
    }

    @Test
    fun `an alias billing names the act once, by its first name`() {
        // Event 13417: the act's own site is andrew-james-sdg.de; Ski-King is its other name.
        val html =
            """
            <html><body><table>
              <tr>
                <td><span class="datum">Sa<br>20.03.</span></td>
                <td><span class="band">&quot; Andrew James SDG alias Ski-King &quot;</span><br>
                  <span class="stil-country">(Country - D)</span></td>
              </tr>
            </table></body></html>
            """.trimIndent()

        val event = scraper.scrape(Jsoup.parse(html, baseUrl), baseUrl).single()
        event.title shouldBe "Andrew James SDG alias Ski-King"
        event.artists.map { it.name } shouldBe listOf("Andrew James SDG")
    }

    @Test
    fun `returns no events when the page has no dated rows`() {
        val html = "<html><body><table><tr><td>No events yet</td></tr></table></body></html>"
        scraper.scrape(Jsoup.parse(html, baseUrl), baseUrl) shouldHaveSize 0
    }

    @Test
    fun `a DJs line names each DJ, and a one-word name keeps its DJ`() {
        splitDjs("DJs Peter + Louie Wray") shouldBe listOf("DJ Peter", "Louie Wray")
        splitDjs("DJ Peter") shouldBe listOf("DJ Peter")
        splitDjs("Djs Kim & Lisa Wu") shouldBe listOf("DJ Kim", "Lisa Wu")
    }
}
