package de.norm.events.scraper.liquidrom

import de.norm.events.event.ArtistRole
import de.norm.events.event.EventType
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldStartWith
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

class LiquidromOverviewPageScraperTest {
    private val baseUrl = "https://www.liquidrom-berlin.de/de/events.php"
    private val clock = Clock.fixed(Instant.parse("2026-10-26T10:00:00Z"), ZoneId.of("Europe/Berlin"))
    private val scraper = LiquidromOverviewPageScraper(clock)

    private val overviewHtml = "liquidrom/liquidrom-overview.html"

    private val events = scraper.scrape(fixtureDocument(overviewHtml, baseUrl), baseUrl)
    private val sessions = events.filter { it.eventType == EventType.PARTY.name }
    private val specials = events.filter { it.eventType == EventType.SHOW.name }

    @Test
    fun `scrape reads every Sound Session and one event per special show`() {
        events shouldHaveSize 26
        sessions shouldHaveSize 21
        specials shouldHaveSize 5
        events.map { it.sourceId }.toSet() shouldHaveSize 26
    }

    @Test
    fun `scrape maps a Sound Session fully`() {
        val session = sessions.first()

        session.title shouldBe "Sound Session mit Vlad Yaki"
        session.eventDate shouldBe LocalDate.of(2026, 10, 27)
        session.startTime shouldBe LocalTime.of(19, 0)
        session.endDate shouldBe LocalDate.of(2026, 10, 27)
        session.endTime shouldBe LocalTime.of(23, 0)
        session.genre shouldBe "Indie Dance, Melodic Techno"
        session.sourceId shouldBe "liquidrom:sound-session-2026-10-27"
        session.sourceUrl shouldBe baseUrl
        session.artists.map { it.name to it.role } shouldContainExactly listOf("Vlad Yaki" to ArtistRole.DJ)
        session.imageUrl.shouldBeNull()
    }

    @Test
    fun `scrape takes a Sound Session's year from its month heading`() {
        sessions.single { it.eventDate == LocalDate.of(2027, 1, 16) }.startTime shouldBe LocalTime.of(14, 0)
        sessions.last().eventDate shouldBe LocalDate.of(2027, 3, 25)
    }

    @Test
    fun `scrape bills every DJ of a shared session`() {
        sessions.last().artists.map { it.name } shouldContainExactly listOf("Tropics", "Sarah", "Collin")
    }

    @Test
    fun `scrape splits a special into its show times on the nearest date`() {
        val ballet = specials.filter { it.title == "Ballet Sur_real" }

        ballet.map { it.startTime } shouldContainExactly listOf(LocalTime.of(19, 30), LocalTime.of(21, 30))
        ballet.first().eventDate shouldBe LocalDate.of(2026, 11, 18)
        ballet.first().sourceId shouldBe "liquidrom:ballet-sur-real-2026-11-18-1930"
        ballet.first().sourceUrl shouldBe "$baseUrl#ballet-sur-real"
        ballet.first().imageUrl shouldBe "https://www.liquidrom-berlin.de/images/events/ballet-sur-real.jpg"
        ballet.first().description!! shouldStartWith "Wasser trägt. Bewegung berührt."
        ballet.first().artists.shouldBeEmpty()
    }

    @Test
    fun `scrape reads a special's time range as one show with an end`() {
        val show = special("LAST FLOAT. FIRST PARTY. | 31. Dezember | 18:00 – 21:00 Uhr").single()

        show.eventDate shouldBe LocalDate.of(2026, 12, 31)
        show.startTime shouldBe LocalTime.of(18, 0)
        show.endDate shouldBe LocalDate.of(2026, 12, 31)
        show.endTime shouldBe LocalTime.of(21, 0)
        show.sourceId shouldBe "liquidrom:last-float-2026-12-31-1800"
    }

    @Test
    fun `scrape ends a special's range after midnight on the next day`() {
        val show = special("31. Dezember | 22:00 - 02:00 Uhr").single()

        show.startTime shouldBe LocalTime.of(22, 0)
        show.endDate shouldBe LocalDate.of(2027, 1, 1)
        show.endTime shouldBe LocalTime.of(2, 0)
    }

    @Test
    fun `scrape leaves the end open for a special that lists its show times`() {
        val shows = special("Mi, 20. Januar | Live-Performances 19:30 & 21:30 Uhr")

        shows.map { it.sourceId } shouldContainExactly listOf("liquidrom:last-float-2027-01-20-1930", "liquidrom:last-float-2027-01-20-2130")
        shows.mapNotNull { it.endTime }.shouldBeEmpty()
        shows.mapNotNull { it.endDate }.shouldBeEmpty()
    }

    @Test
    fun `scrape credits the presenter a special names`() {
        val illumina = specials.filter { it.title == "ILLUMINA · A Live Light Experience" }

        illumina.map { it.startTime } shouldContainExactly listOf(LocalTime.of(19, 30), LocalTime.of(20, 30), LocalTime.of(21, 30))
        illumina.first().eventDate shouldBe LocalDate.of(2026, 12, 9)
        illumina.first().promoters shouldContainExactly listOf("Loooop")
        // Event 11631: a <br><br> parts the paragraphs.
        illumina.first().description!! shouldStartWith "Am 9. Dezember wird das LIQUIDROM zur Bühne"
        illumina.first().description!! shouldContain "LED-Tools.\n\nMit fließenden Bewegungen"
    }

    @Test
    fun `scrape drops a past night`() {
        val later = Clock.fixed(Instant.parse("2026-11-20T10:00:00Z"), ZoneId.of("Europe/Berlin"))

        val upcoming = LiquidromOverviewPageScraper(later).scrape(fixtureDocument(overviewHtml, baseUrl), baseUrl)

        upcoming.none { it.eventDate < LocalDate.of(2026, 11, 20) } shouldBe true
        upcoming.none { it.title == "Ballet Sur_real" } shouldBe true
    }

    @Test
    fun `scrape returns nothing for a page without a programme`() {
        scraper.scrape(Jsoup.parse("<html><body></body></html>", baseUrl), baseUrl).shouldBeEmpty()
    }

    private fun special(dateLine: String): List<ScrapedEvent> {
        val html = """<ul class="saunaslider"><li><div id="last-float"><h2>Last Float</h2><h5>$dateLine</h5></div></li></ul>"""
        return scraper.scrape(Jsoup.parse(html, baseUrl), baseUrl)
    }
}
