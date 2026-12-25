package de.norm.events.scraper.zbar

import de.norm.events.common.stripMarkupOrNull
import de.norm.events.event.ArtistRole
import de.norm.events.event.EventType
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotContain
import io.kotest.matchers.string.shouldStartWith
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import java.time.LocalDate
import java.time.LocalTime

/** Unit tests for [ZBarOverviewPageScraper], against a saved copy of the real programme page. */
class ZBarOverviewPageScraperTest {
    private val scraper = ZBarOverviewPageScraper()
    private val baseUrl = "https://zbarberlin.com/kulturprogramm/"

    private val events: List<ScrapedEvent> by lazy {
        scraper.scrape(fixtureDocument("zbar/zbar-overview.html", baseUrl), baseUrl)
    }

    private fun page(vararg blocks: String) = Jsoup.parse("""<div class="entry-content">${blocks.joinToString("")}</div>""", baseUrl)

    private fun dateLine(text: String) = """<p class="has-secondary-background-color has-background"><strong>$text</strong></p>"""

    @Test
    fun `scrape reads every dated night`() {
        events shouldHaveSize 22
        events.first().eventDate shouldBe LocalDate.of(2026, 10, 21)
        events.last().eventDate shouldBe LocalDate.of(2026, 12, 5)
    }

    @Test
    fun `scrape maps a fully populated night`() {
        val event = events.single { it.eventDate == LocalDate.of(2026, 10, 21) }

        event.title shouldBe "Hold my Beer | A Storytelling show"
        event.eventType shouldBe "COMEDY"
        event.startTime shouldBe LocalTime.of(20, 0)
        event.promoters shouldContainExactly listOf("Nav Jain")
        event.ticketUrl shouldBe "https://www.eventbrite.com/e/hold-my-beer-a-storytelling-show-tickets-2002066203910"
        event.imageUrl shouldBe "https://zbarberlin.com/wp-content/uploads/2026/10/new-hold-my-beer-poster.png"
        event.sourceUrl shouldBe baseUrl
        event.sourceId shouldBe "z_bar:2026-10-21-hold-my-beer-a-storytelling-show"
        event.description!! shouldStartWith "Get ready to laugh and gasp"
        event.description shouldNotContain "©"
        event.description shouldNotContain "instagram.com"
    }

    @Test
    fun `one date line with two dates is two nights`() {
        val slams = events.filter { it.title == "Guerilla Slam" }

        slams.map { it.eventDate } shouldContainExactly listOf(LocalDate.of(2026, 10, 29), LocalDate.of(2026, 11, 26))
        slams.first().eventType shouldBe "READING"
    }

    @Test
    fun `a night without a heading takes its title from its Eventbrite link`() {
        events.single { it.eventDate == LocalDate.of(2026, 12, 5) && it.startTime == LocalTime.of(22, 0) }.title shouldBe
            "Unsafe Space A Dark Comedy Open Mic About Trauma"
    }

    @Test
    fun `a night named only on its flyer is skipped`() {
        events.map { it.eventDate } shouldNotContain LocalDate.of(2026, 10, 22)
    }

    @Test
    fun `the date typo 14 11 comma 2026 reads as a date and not as a clock`() {
        events.single { it.eventDate == LocalDate.of(2026, 11, 14) }.startTime shouldBe LocalTime.of(20, 0)
    }

    @Test
    fun `an Arabic date line beside the Latin one opens no night of its own`() {
        val event = events.single { it.eventDate == LocalDate.of(2026, 11, 5) }

        event.title shouldBe "„Laugh with Us“ Arabic Stand Up Comedy Night"
        event.ticketUrl shouldBe "https://levanto-entertainment.ticket-souq.com/events/172321"
    }

    @Test
    fun `a free reading is typed and marked free, and its credit names the promoter`() {
        val event = events.single { it.title == "Lesebühne DEO" }

        event.eventType shouldBe "READING"
        event.free shouldBe true
        event.promoters shouldContainExactly listOf("F. Hauser")
        event.ticketUrl.shouldBeNull()
    }

    @Test
    fun `a short film night is a screening`() {
        events.single { it.title == "Short Cutz – Kurzfilmprogramm" }.eventType shouldBe "SCREENING"
    }

    @Test
    fun `a recurring night without a date and a Turkish date line are skipped`() {
        val page =
            page(
                dateLine("Every Sunday, 08:30pm"),
                "<h6>New York Comedy Show</h6>",
                dateLine("30 Ekim Cuma 20:00"),
                "<h6>KURULU DÜZEN Stand Up</h6>"
            )

        scraper.scrape(page, baseUrl).shouldBeEmpty()
    }

    @Test
    fun `a private booking is skipped and the comedy night after it stays`() {
        val page =
            page(
                dateLine("So. 01.11.2026, 18:00 Uhr"),
                "<h6><strong>Private Veranstaltung, Bar offen ab 18 Uhr</strong></h6>",
                dateLine("Sa. 07.11.2026, 18:00 Uhr"),
                "<h6>Geschlossene Gesellschaft</h6>",
                dateLine("Mo. 02.11.2026, 20:00 Uhr"),
                "<h6>Open Mic Comedy Night – no private veranstaltung, everyone welcome to the longest open mic in town</h6>"
            )

        val event = scraper.scrape(page, baseUrl).single()
        event.eventDate shouldBe LocalDate.of(2026, 11, 2)
        event.eventType shouldBe "COMEDY"
    }

    @Test
    fun `a title that ends w slash a name bills that comedian, and a title without one bills nobody`() {
        // Event 13240.
        val page =
            page(
                dateLine("Fr. 05.02.2027, 20:30 Uhr"),
                "<h6>English Stand Up Comedy – w/ Žana Fejzić</h6>",
                dateLine("Sa. 06.02.2027, 20:00 Uhr"),
                "<h6>Live Impro Comedy (jedes Mal anders)</h6>"
            )

        scraper.scrape(page, baseUrl).map { event -> event.artists.map { it.name to it.role } } shouldContainExactly
            listOf(listOf("Žana Fejzić" to ArtistRole.HEADLINER), emptyList())
    }

    // Event 21504 billed nobody, though its text introduces the comedian.
    @Test
    fun `a comedy night bills the one comedian its text introduces`() {
        val page =
            page(
                dateLine("Sa. 02.01.2027, 18:30 Uhr"),
                "<h6>Ah! My Kid’s A German – Stand Up Comedy in English</h6>",
                "<p>American comedian Max Muster — one half of a comedy duo — thought moving to Germany would be the culture shock.</p>",
                dateLine("So. 03.01.2027, 20:00 Uhr"),
                "<h6>Open Mic Comedy</h6>",
                "<p>Every comedian Erika Beispiel or comedian Otto Probe can sign up.</p>"
            )

        scraper.scrape(page, baseUrl).map { event -> event.artists.map { it.name } } shouldContainExactly
            listOf(listOf("Max Muster"), emptyList())
    }

    @Test
    fun `a LIVE title is a concert by the act it names, without its friends (event 17772)`() {
        val night = scraper.scrape(page(dateLine("Sa. 19.12.2026, 20:00 Uhr"), "<h6>LIVE:  June Kater &amp; friends</h6>"), baseUrl).single()

        night.eventType shouldBe EventType.CONCERT.name
        night.artists.map { it.name to it.role } shouldContainExactly listOf("June Kater" to ArtistRole.HEADLINER)
    }

    @Test
    fun `a month header ends the night before it and opens none`() {
        val page =
            page(
                dateLine("Sa. 21.11.2026, 20:00 Uhr"),
                "<h6>Lesung</h6>",
                """<p class="has-primary-background-color has-background">VORSCHAU</p>""",
                "<p>Text of the next section</p>"
            )

        val event = scraper.scrape(page, baseUrl).single()
        event.description.shouldBeNull()
    }

    @Test
    fun `a dotted time is not read as a clock`() {
        val page = page(dateLine("Sa. 21.11.2026, 20.00 Uhr"), "<h6>Lesung</h6>")

        scraper
            .scrape(page, baseUrl)
            .single()
            .startTime
            .shouldBeNull()
    }

    @Test
    fun `a clock before noon with no meridiem is an evening clock on both nights of the line`() {
        // The page on 2026-12-04: a Spanish host types a 12-hour clock and no `pm` (#5985).
        val nights = scraper.scrape(page(dateLine("Viernes 04.12. + 11.12.2026, 07:30 hrs"), "<h6>Berlín en Español #28</h6>"), baseUrl)

        nights.associate { it.eventDate to it.startTime } shouldBe
            mapOf(LocalDate.of(2026, 12, 4) to LocalTime.of(19, 30), LocalDate.of(2026, 12, 11) to LocalTime.of(19, 30))
    }

    @ParameterizedTest
    @CsvSource(
        "'08:00 pm', 20:00",
        "'08:30pm', 20:30",
        "'19:30', 19:30",
        "'19:30 hrs', 19:30",
        "'12:30', 12:30",
        "'12:30 pm', 12:30",
        "'11:00 am', 11:00",
        "'12:15 am', 00:15",
        "'00:30', 00:30"
    )
    fun `a clock with a meridiem, a 24-hour clock and a clock at noon or midnight read as typed`(
        clock: String,
        expected: LocalTime
    ) {
        scraper.scrape(page(dateLine("Sa. 05.12.2026, $clock"), "<h6>Lesung</h6>"), baseUrl).single().startTime shouldBe expected
    }

    @ParameterizedTest
    @CsvSource("'1:00', 13:00", "'11:59', 23:59")
    fun `the evening rule covers every hour from 1 to 11`(
        clock: String,
        expected: LocalTime
    ) {
        scraper.scrape(page(dateLine("Sa. 05.12.2026, $clock"), "<h6>Lesung</h6>"), baseUrl).single().startTime shouldBe expected
    }

    @Test
    fun `a struck date beside CANCELLED is a cancelled night, and the next night is not`() {
        // The page on 2026-11-15: `<s>Sun. 15.11.2026, 06:30 pm</s> CANCELLED!` over a struck title (#5084).
        val nights = scraper.scrape(fixtureDocument("zbar/zbar-overview-cancelled.html", baseUrl), baseUrl)

        val cancelled = nights.single { it.eventDate == LocalDate.of(2026, 11, 15) }
        cancelled.title shouldBe "Ah! My Kid’s A German – Stand Up Comedy in English"
        cancelled.status shouldBe "CANCELLED"
        nights.single { it.eventDate == LocalDate.of(2026, 11, 16) }.status shouldBe "SCHEDULED"
        nights.filter { it.status == "CANCELLED" } shouldHaveSize 1
    }

    @Test
    fun `only the struck date of a two-night line is cancelled`() {
        val line = """<p class="has-secondary-background-color has-background"><s>Do. 29.10.</s> + Do. 26.11.2026, 20:00 <strong>ABGESAGT</strong></p>"""

        val nights = scraper.scrape(page(line, "<h6>Lesebühne</h6>"), baseUrl)

        nights.associate { it.eventDate to it.status } shouldBe
            mapOf(LocalDate.of(2026, 10, 29) to "CANCELLED", LocalDate.of(2026, 11, 26) to "SCHEDULED")
    }

    @Test
    fun `a struck date with no cancellation word beside it stays scheduled`() {
        val line = """<p class="has-secondary-background-color has-background"><s>Fr. 20.11.2026, 20:00</s> Fr. 27.11.2026, 20:00</p>"""

        scraper.scrape(page(line, "<h6>Lesebühne</h6>"), baseUrl).map { it.status }.distinct() shouldContainExactly listOf("SCHEDULED")
    }

    // A host bolds an act's name in the prose and sets a slam's blurb in italic (#6023).
    @Test
    fun `keeps the bold and italic of the description`() {
        val descriptions = events.mapNotNull { it.description }

        descriptions.any { "🎤 **MITTE BITTE** ist ein neues deutschsprachiges Comedy Open Mic" in it } shouldBe true
        descriptions.any { "_Poetry Slam hat ein neues Zuhause unterm Dach der Z-Bar._" in it } shouldBe true
    }

    // Every night of both pages strips to the description stored before #6023, whitespace aside.
    @Test
    fun `strips the markup to the plain description stored before`() {
        listOf("zbar-overview.html", "zbar-overview-cancelled.html").forEach { fixture ->
            val document = fixtureDocument("zbar/$fixture", baseUrl)
            val plain = ZBarOverviewPageScraper(keepMarkup = false).scrape(document, baseUrl).map { it.description?.collapsed() }

            scraper.scrape(document, baseUrl).map { stripMarkupOrNull(it.description)?.collapsed() } shouldBe plain
        }
    }

    private fun String.collapsed() = replace(Regex("""\s+"""), " ").trim()

    @Test
    fun `scrape returns no events for an empty page`() {
        scraper.scrape(Jsoup.parse("<html><body></body></html>", baseUrl), baseUrl).shouldBeEmpty()
    }
}
