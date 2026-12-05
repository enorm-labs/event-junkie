package de.norm.events.scraper.badehaus

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import de.norm.events.common.stripMarkupOrNull
import de.norm.events.event.EventStatus
import de.norm.events.event.EventType
import de.norm.events.genretag.descriptionGenres
import de.norm.events.scraper.descriptionText
import de.norm.events.scraper.fixtureDocument
import de.norm.events.scraper.withWeekdayWarnings
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.kotest.matchers.string.shouldStartWith
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import java.time.LocalDate
import java.time.LocalTime

/**
 * Unit tests for [BadehausDetailPageScraper].
 *
 * Parses real `/events/<slug>/` detail snapshots and asserts the enriched fields
 * the listing card omits — description, start time (`Beginn`) and promoter.
 */
class BadehausDetailPageScraperTest {
    private val scraper = BadehausDetailPageScraper()

    private fun <T> withScraperWarnings(
        level: Level = Level.WARN,
        block: () -> T
    ): Pair<T, List<ILoggingEvent>> {
        val logger = LoggerFactory.getLogger(BadehausDetailPageScraper::class.java) as Logger
        val appender = ListAppender<ILoggingEvent>().apply { start() }
        logger.addAppender(appender)
        return try {
            block() to appender.list.filter { it.level == level }
        } finally {
            logger.detachAppender(appender)
            appender.stop()
        }
    }

    @Test
    fun `parses description, start time and promoter from a detail page`() {
        val url = "https://badehaus-berlin.com/events/dominic-donner/"
        val event = scraper.scrape(fixtureDocument("badehaus/badehaus-detail-promoter.html", url), url)
        event.shouldNotBeNull()

        event.title shouldBe "DOMINIC DONNER"
        event.eventDate shouldBe LocalDate.of(2026, 12, 4)
        event.doorsTime shouldBe LocalTime.of(19, 0)
        event.startTime shouldBe LocalTime.of(20, 0)
        event.promoters shouldBe listOf("Greyzone")
        event.description.shouldNotBeNull()
        event.description shouldStartWith "Dominic Donner is an emerging artist"
        event.sourceId shouldBe "badehaus:dominic-donner"
        event.sourceUrl shouldBe url
    }

    @Test
    fun `parses a detail page without a start time or promoter`() {
        val url = "https://badehaus-berlin.com/events/drunken-swallows/"
        val event = scraper.scrape(fixtureDocument("badehaus/badehaus-detail-concert.html", url), url)
        event.shouldNotBeNull()

        event.title shouldBe "DRUNKEN SWALLOWS"
        event.eventDate shouldBe LocalDate.of(2026, 9, 25)
        event.doorsTime shouldBe LocalTime.of(19, 0)
        // This event lists only doors (Einlass), no Beginn, and no promoter.
        event.startTime shouldBe null
        event.promoters shouldHaveSize 0
        event.description.shouldNotBeNull()
        event.description shouldContain "ECHOS ALTER TAGE"
    }

    @Test
    fun `reads doors and start from the English Doors and Start labels`() {
        // Kemo The Blaxican: "Doors: 19:00h | Start 20:00h" — the page labels in English with an `h` suffix (#1497).
        val url = "https://badehaus-berlin.com/events/kemo-the-blaxican/"
        val event = scraper.scrape(fixtureDocument("badehaus/badehaus-detail-english-labels.html", url), url)
        event.shouldNotBeNull()

        event.doorsTime shouldBe LocalTime.of(19, 0)
        event.startTime shouldBe LocalTime.of(20, 0)
        event.description.shouldNotBeNull() shouldNotContain "Doors:"
    }

    @Test
    fun `reads the start from the verb that labels it, and keeps the donation sentences as the price note`() {
        // "Doors 19:30 / Quiz starts 20:00": the venue's phrasing for its recurring quiz, where the
        // verb carries the label and a second clock follows it (#1681).
        val url = "https://badehaus-berlin.com/events/pubquiz-with-simply-quiz-184/"
        val event = scraper.scrape(fixtureDocument("badehaus/badehaus-detail-donation-quiz.html", url), url)
        event.shouldNotBeNull()

        event.doorsTime shouldBe LocalTime.of(19, 30)
        event.startTime shouldBe LocalTime.of(20, 0)
        // The night sells no ticket, so what a visitor pays is a sentence and nothing else holds it.
        event.priceNote shouldBe
            "The event is donation-based. We suggest a donation of 2–5 € at the door to help keep the Pub Quiz running."
        event.pricePresale shouldBe null
        event.free shouldBe false
    }

    // The venue bolds a notice, a support line or a recurring date (#5983); the notice and the price note stay plain.
    @Test
    fun `keeps the bold of the description and reads the notice from the plain copy`() {
        val url = "https://badehaus-berlin.com/events/max-grimm-2/"
        val event = scraper.scrape(fixtureDocument("badehaus/badehaus-detail-postponed.html", url), url).shouldNotBeNull()

        event.description.shouldNotBeNull() shouldContain "**Das Konzert wurde auf den 27.02.2027 verschoben;"
        event.statusNote shouldBe "Das Konzert wurde auf den 27.02.2027 verschoben;"
    }

    @Test
    fun `reads a donation sentence the page sets in bold as a plain price note`() {
        val url = "https://badehaus-berlin.com/events/quiz/"
        val html =
            """
            <div class="em-event-single"><h3>Mi. 09.12.2026 | 19:00 UHR</h3><h1>Quiz</h1>
            <p><b>The event is donation-based.</b> Bring friends.</p></div>
            """.trimIndent()
        val event = scraper.scrape(Jsoup.parse(html, url), url).shouldNotBeNull()

        event.description shouldBe "**The event is donation-based.** Bring friends."
        event.priceNote shouldBe "The event is donation-based."
    }

    // The notice and the donation rules read the plain copy, so every fixture reads the words it read before #5983.
    @Test
    fun `strips the markup to the plain text the readers read before`() {
        val paragraphs =
            FIXTURES.flatMap { fixtureDocument("badehaus/badehaus-detail-$it.html", "https://badehaus-berlin.com/").select(".em-event-single p") }
        paragraphs.mapNotNull { it.descriptionText(keepMarkup = true) }.count { "**" in it } shouldBeGreaterThan 3
        paragraphs.forEach { stripMarkupOrNull(it.descriptionText(keepMarkup = true)) shouldBe it.descriptionText() }
    }

    // The card's one VERLEGT class covers both changes; the opening notice says which (#1578).
    @Test
    fun `reads a postponement from the opening notice`() {
        val url = "https://badehaus-berlin.com/events/max-grimm-2/"
        val event = scraper.scrape(fixtureDocument("badehaus/badehaus-detail-postponed.html", url), url).shouldNotBeNull()

        event.title shouldBe "Max Grimm"
        event.status shouldBe EventStatus.POSTPONED.name
        event.statusNote shouldBe "Das Konzert wurde auf den 27.02.2027 verschoben;"
        val entity = event.toEventEntity(venueId = 1, venueSlug = "badehaus", eventSourceId = 1)
        entity.status shouldBe EventStatus.POSTPONED.name
        entity.relocatedTo.shouldBeNull()
    }

    @Test
    fun `reads a move from the opening notice, and the boundary finds the destination in it`() {
        val url = "https://badehaus-berlin.com/events/forager/"
        val event = scraper.scrape(fixtureDocument("badehaus/badehaus-detail-relocated.html", url), url).shouldNotBeNull()

        event.status shouldBe EventStatus.RELOCATED.name
        event.statusNote.shouldNotBeNull() shouldContain "vom Badehaus ins Mikropol verlegt"
        val entity = event.toEventEntity(venueId = 1, venueSlug = "badehaus", eventSourceId = 1)
        entity.status shouldBe EventStatus.RELOCATED.name
        entity.relocatedTo shouldBe "Mikropol"
    }

    @Test
    fun `reads a dot-separated doors and start time and keeps them out of the description`() {
        val url = "https://badehaus-berlin.com/events/forager/"
        val event = scraper.scrape(fixtureDocument("badehaus/badehaus-detail-relocated.html", url), url).shouldNotBeNull()

        event.doorsTime shouldBe LocalTime.of(19, 0)
        event.startTime shouldBe LocalTime.of(20, 0)
        event.description.orEmpty() shouldNotContain "Einlass: 19.00"
    }

    @Test
    fun `keeps a show scheduled when the notice moved it to this very date`() {
        val url = "https://badehaus-berlin.com/events/futurebae/"
        val event = scraper.scrape(fixtureDocument("badehaus/badehaus-detail-moved-here.html", url), url).shouldNotBeNull()

        event.eventDate shouldBe LocalDate.of(2026, 9, 22)
        // "vom 25.02.26 auf den 22.09.26 verschoben" is the story of this date, not a change to it.
        event.status shouldBe EventStatus.SCHEDULED.name
        event.statusNote.shouldBeNull()
    }

    @Test
    fun `leaves a page whose blurb carries no notice scheduled`() {
        val url = "https://badehaus-berlin.com/events/dominic-donner/"
        val event = scraper.scrape(fixtureDocument("badehaus/badehaus-detail-promoter.html", url), url).shouldNotBeNull()

        event.status shouldBe EventStatus.SCHEDULED.name
        event.statusNote.shouldBeNull()
    }

    @Test
    fun `keeps the meridiem of an English 12-hour start, and reads the category as the type`() {
        // Call Me Maybe: "Start: 11:30 pm • Minimum Age: 18", "Categorised Party" (#1949, #1950).
        val url = "https://badehaus-berlin.com/events/call-me-maybe-2000s-2010s-pop-party-9/"
        val event = scraper.scrape(fixtureDocument("badehaus/badehaus-detail-party-twelve-hour.html", url), url)
        event.shouldNotBeNull()

        event.startTime shouldBe LocalTime.of(23, 30)
        event.eventType shouldBe EventType.PARTY.name
    }

    @Test
    fun `reads a 12-hour doors and start time written without a space`() {
        // The Swag Jam: "Door open: 8:00pm / Show starts: 8:30pm".
        val url = "https://badehaus-berlin.com/events/the-swag-jam-132/"
        val event = scraper.scrape(fixtureDocument("badehaus/badehaus-detail-twelve-hour-no-space.html", url), url)
        event.shouldNotBeNull()

        event.doorsTime shouldBe LocalTime.of(20, 0)
        event.startTime shouldBe LocalTime.of(20, 30)
    }

    @Test
    fun `reads a Concert category as a concert`() {
        val url = "https://badehaus-berlin.com/events/gauchito-club/"
        val event = scraper.scrape(fixtureDocument("badehaus/badehaus-detail-concert-category.html", url), url)
        event.shouldNotBeNull()

        event.eventType shouldBe EventType.CONCERT.name
    }

    // Café com Samba is a dance workshop and a free-dance session, filed under Interactive: out of scope (EVENT_SCOPE.md §3.2, #5608).
    @Test
    fun `files a page categorised Interactive as out of scope`() {
        val url = "https://badehaus-berlin.com/events/cafe-com-samba-berlin-4/"
        val (outOfScope, lines) = withScraperWarnings(Level.INFO) { scraper.isOutOfScope(fixtureDocument("badehaus/badehaus-detail-interactive.html", url)) }

        outOfScope shouldBe true
        lines.single().formattedMessage shouldBe "Skipping Badehaus 'Interactive' event 'Café com Samba Berlin': out of scope"
    }

    @Test
    fun `keeps a page categorised Concert in scope`() {
        val url = "https://badehaus-berlin.com/events/gauchito-club/"
        scraper.isOutOfScope(fixtureDocument("badehaus/badehaus-detail-concert-category.html", url)) shouldBe false
    }

    @Test
    fun `logs an unknown category once and leaves the type to the overview`() {
        val url = "https://badehaus-berlin.com/events/cafe-com-samba-berlin-4/"
        val document = fixtureDocument("badehaus/badehaus-detail-interactive.html", url)
        document.selectFirst(".post-meta a[rel~=category]").shouldNotBeNull().text("Lecture")

        val (event, warnings) = withScraperWarnings { scraper.scrape(document, url) }

        event.shouldNotBeNull().eventType shouldBe null
        warnings.single().formattedMessage shouldBe "Category 'Lecture' maps to no event type, the listing's type stays"
    }

    @Test
    fun `leaves the type to the overview when the page has no category`() {
        val url = "https://badehaus-berlin.com/events/dominic-donner/"
        scraper.scrape(fixtureDocument("badehaus/badehaus-detail-promoter.html", url), url).shouldNotBeNull().eventType shouldBe null
    }

    @Test
    fun `returns null when the page has no event container`() {
        val url = "https://badehaus-berlin.com/events/whatever/"
        val html = "<html><body><div class='content'><p>Not an event</p></div></body></html>"
        scraper.scrape(Jsoup.parse(html, url), url) shouldBe null
    }

    @Test
    fun `keeps a support line apart from the blurb, so the blurb's genre is read`() {
        // Event 13245.
        val url = "https://badehaus-berlin.com/events/noah-gundersen/"
        val html =
            """
            <div class="em-event-single"><h3>So. 31.01.2027 | 19:00 UHR</h3><h1>Noah Gundersen</h1>
            <p>31.01.2027<br />Badehaus Berlin<br />Einlass 19:00<br />Beginn 20:00</p>
            <p>Support: ZANDER HAWLEY<br />
            Noah Gundersen ist ein für den Emmy nominierter amerikanischer Singer-Songwriter aus dem pazifischen Nordwesten.<br />
            Seit seinem Durchbruch im Jahr 2014 hat sich Gundersen eine treue weltweite Fangemeinde aufgebaut.</p></div>
            """.trimIndent()

        val description =
            scraper
                .scrape(Jsoup.parse(html, url), url)
                .shouldNotBeNull()
                .description
                .shouldNotBeNull()

        description.lines() shouldBe
            listOf(
                "Support: ZANDER HAWLEY",
                "Noah Gundersen ist ein für den Emmy nominierter amerikanischer Singer-Songwriter aus dem pazifischen Nordwesten.",
                "Seit seinem Durchbruch im Jahr 2014 hat sich Gundersen eine treue weltweite Fangemeinde aufgebaut."
            )
        descriptionGenres(description) shouldContain "Singer-Songwriter"
    }

    @Test
    fun `drops the meta paragraph whole, its date and venue lines too`() {
        val url = "https://badehaus-berlin.com/events/show/"
        val html =
            """
            <div class="em-event-single"><h3>Fr. 20.11.2026 | 19:00 UHR</h3><h1>Show</h1>
            <p>20.11.2026<br />Badehaus Berlin<br />Doors: 19:00h<br />Start: 20:00h</p></div>
            """.trimIndent()

        scraper
            .scrape(Jsoup.parse(html, url), url)
            .shouldNotBeNull()
            .description
            .shouldBeNull()
    }

    @Test
    fun `moves a page whose weekday names the neighbouring month`() {
        // 3 September 2026 is a Thursday; the Saturday the heading names is 3 October.
        val url = "https://badehaus-berlin.com/events/show/"
        val html = """<div class="em-event-single"><h1>Show</h1><h3>Sa. 03.09.2026 | 19:00 UHR</h3></div>"""
        val (event, warnings) = withWeekdayWarnings { scraper.scrape(Jsoup.parse(html, url), url) }

        event.shouldNotBeNull().eventDate shouldBe LocalDate.of(2026, 10, 3)
        warnings shouldHaveSize 1
    }

    private companion object {
        val FIXTURES =
            listOf(
                "concert",
                "concert-category",
                "donation-quiz",
                "english-labels",
                "interactive",
                "moved-here",
                "party-twelve-hour",
                "postponed",
                "promoter",
                "relocated",
                "twelve-hour-no-space"
            )
    }
}
