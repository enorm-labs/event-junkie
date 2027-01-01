package de.norm.events.scraper.paloma

import de.norm.events.common.ArtistLinkKind.INSTAGRAM
import de.norm.events.common.ArtistLinkKind.SOUNDCLOUD
import de.norm.events.common.BERLIN
import de.norm.events.event.ArtistRole
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime

/** Unit tests for [PalomaProgrammPageScraper], against a saved copy of the real programme. */
class PalomaProgrammPageScraperTest {
    private val clock = Clock.fixed(Instant.parse("2026-10-16T12:00:00Z"), BERLIN)
    private val scraper = PalomaProgrammPageScraper(clock)
    private val baseUrl = "https://www.palomabar.de/programm.php"

    private val events: List<ScrapedEvent> by lazy {
        scraper.scrape(fixtureDocument("paloma/paloma-overview.html", baseUrl), baseUrl)
    }

    private fun night(date: String) = events.single { it.eventDate == LocalDate.parse(date) }

    private fun djs(date: String) = night(date).artists.map { it.name }

    @Test
    fun `scrape reads every night of the programme`() {
        events shouldHaveSize 10
        events.map { it.eventDate.dayOfMonth } shouldContainExactly listOf(16, 17, 18, 22, 23, 24, 25, 29, 30, 31)
        events.map { it.eventDate.year }.distinct() shouldContainExactly listOf(2026)
    }

    @Test
    fun `scrape maps a night with both parties in the title and every DJ`() {
        val event = night("2026-10-16")

        event.title shouldBe "OPERATE / SCION VERSIONS"
        event.eventType shouldBe "PARTY"
        event.startTime shouldBe LocalTime.of(22, 0)
        event.doorsTime.shouldBeNull()
        event.sourceUrl shouldBe baseUrl
        event.sourceId shouldBe "paloma:2026-10-16"
        event.artists.map { it.role }.distinct() shouldContainExactly listOf(ArtistRole.DJ)
        djs("2026-10-16") shouldContainExactly listOf("TMSN", "BEN MONO", "MATTIK", "CAMPBELL", "DJ PETE", "RENÉ LÖWE")
    }

    @Test
    fun `a night whose first party cell is empty takes its title from the next one`() {
        val event = night("2026-10-18")

        event.title shouldBe "OYSTER HOUR"
        event.startTime shouldBe LocalTime.of(15, 0)
        djs("2026-10-18") shouldContainExactly listOf("KARETE BU", "MAX I.", "ROBIN KOCH", "JAVIER BÄHR", "LEZARDS")
    }

    @Test
    fun `a party named twice in one night is titled once`() {
        night("2026-10-25").title shouldBe "FLEEZE - FLIRT RECORDS & BREEZE"
    }

    @Test
    fun `a DJ without links is still billed`() {
        djs("2026-10-23") shouldContainExactly listOf("CHO ROOM", "SPRITEEYEZ", "ANROLE", "LAVAN", "AQWEA")
    }

    @Test
    fun `each DJ takes the links of its own row`() {
        val links = night("2026-10-16").artists.associate { it.name to it.links }

        links["BEN MONO"] shouldBe
            mapOf(SOUNDCLOUD to "https://soundcloud.com/benmono", INSTAGRAM to "https://www.instagram.com/benmono_operate/")
        links["RENÉ LÖWE"] shouldBe mapOf(SOUNDCLOUD to "https://soundcloud.com/vainqueurofficial")
        night("2026-10-23").artists.single { it.name == "ANROLE" }.links shouldBe emptyMap()
    }

    @Test
    fun `a SoundCloud short link is left out, because it can lead to a track`() {
        night("2026-10-18").artists.single { it.name == "MAX I." }.links shouldBe mapOf(INSTAGRAM to "https://www.instagram.com/maxis.rael/")
    }

    @Test
    fun `the year rolls over for a January night`() {
        val html =
            """
            <div><div><b>FREITAG 01/01 23:00</b></div>
            <div><table><tr><td><b><div>NEW YEAR</div></b></td></tr><tr><td class=kotti_online_td>DJ ONE&nbsp;</td></tr></table></div></div>
            """.trimIndent()

        val event = scraper.scrape(Jsoup.parse(html, baseUrl), baseUrl).single()

        event.eventDate shouldBe LocalDate.of(2027, 1, 1)
        event.title shouldBe "NEW YEAR"
    }

    @Test
    fun `a page without a programme yields nothing`() {
        scraper.scrape(Jsoup.parse("<html><body><p>Closed</p></body></html>", baseUrl), baseUrl).shouldBeEmpty()
    }

    private fun block(
        heading: String,
        vararg djs: String
    ): List<ScrapedEvent> {
        val rows = djs.joinToString("") { "<tr><td class=kotti_online_td>$it&nbsp;</td></tr>" }
        val html = "<div><div><b>$heading</b></div><div><table><tr><td><b><div>A PARTY</div></b></td></tr>$rows</table></div></div>"
        return scraper.scrape(Jsoup.parse(html, baseUrl), baseUrl)
    }

    @Test
    fun `a class, the community DJs and a secret act bill nobody (events 15433 and 15439)`() {
        val night = block("SAMSTAG 05/12 22:00", "DOREEN", "HOUSE DANCE CLASS BY SONIA", "COMMUNITY DJS", "SECRET ACT").single()

        night.artists.map { it.name } shouldContainExactly listOf("DOREEN")
    }

    @Test
    fun `a night with no time, or the midnight placeholder, has no start`() {
        val untimed = block("SONNTAG 06/12", "ORIK").single()
        untimed.eventDate shouldBe LocalDate.of(2026, 12, 6)
        untimed.startTime.shouldBeNull()

        block("DONNERSTAG 10/12 00:00", "MAT FINK").single().startTime.shouldBeNull()
    }
}
