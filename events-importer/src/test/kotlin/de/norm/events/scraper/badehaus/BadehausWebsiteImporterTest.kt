package de.norm.events.scraper.badehaus

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import de.norm.events.event.EventStatus
import de.norm.events.event.EventType
import de.norm.events.scraper.FetchResult
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.ImportResult
import de.norm.events.scraper.LogFields
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.fixtureDocument
import de.norm.events.scraper.stubFetcher
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.jsoup.Jsoup
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import java.time.LocalTime

/**
 * Unit tests for [BadehausWebsiteImporter].
 *
 * Two detail pages (a concert with a promoter + start time, and a plain concert) are stubbed
 * explicitly; every other discovered event degrades to its overview data. Focuses on the overview
 * ↔ detail merge.
 */
class BadehausWebsiteImporterTest {
    private val htmlFetcher: HtmlFetcher = mockk()
    private lateinit var importer: BadehausWebsiteImporter
    private val sourceUrl = "https://badehaus-berlin.com/events/"
    private val donnerUrl = "https://badehaus-berlin.com/events/dominic-donner/"
    private val drunkenUrl = "https://badehaus-berlin.com/events/drunken-swallows/"
    private val futurebaeUrl = "https://badehaus-berlin.com/events/futurebae/"

    @BeforeEach
    fun setUp() {
        importer = BadehausWebsiteImporter(htmlFetcher)

        coEvery { htmlFetcher.fetch(sourceUrl, any(), any()) } returns
            FetchResult.Success(
                document = fixtureDocument("badehaus/badehaus-events.html", sourceUrl),
                etag = "\"bh-etag\"",
                lastModified = "Mon, 06 Jul 2026 09:00:00 GMT"
            )

        stubFetcher(
            donnerUrl to "badehaus/badehaus-detail-promoter.html",
            drunkenUrl to "badehaus/badehaus-detail-concert.html",
            fetcher = htmlFetcher
        )

        // Every other detail page returns an empty document, so the importer
        // degrades to the overview data for those events.
        coEvery {
            htmlFetcher.fetchDocument(match { it != donnerUrl && it != drunkenUrl })
        } returns Jsoup.parse("<html><body></body></html>", sourceUrl)
    }

    private fun events(result: ImportResult): List<ScrapedEvent> {
        result.shouldBeInstanceOf<ImportResult.Success>()
        return result.events
    }

    @Test
    fun `imports all events and propagates conditional headers`() =
        runTest {
            val result = importer.importEvents(sourceUrl)
            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events shouldHaveSize 90
            result.etag shouldBe "\"bh-etag\""
            result.lastModified shouldBe "Mon, 06 Jul 2026 09:00:00 GMT"
        }

    @Test
    fun `enriches an event with detail-page promoter, start time and description`() =
        runTest {
            val donner = events(importer.importEvents(sourceUrl)).first { it.sourceId == "badehaus:dominic-donner" }
            // From the detail page:
            donner.promoters shouldBe listOf("Greyzone")
            donner.startTime shouldBe LocalTime.of(20, 0)
            donner.description.shouldNotBeNull()
            // From the overview page:
            donner.eventType shouldBe EventType.CONCERT.name
            donner.doorsTime shouldBe LocalTime.of(19, 0)
        }

    @Test
    fun `keeps overview description gap when the detail page has no promoter or start time`() =
        runTest {
            val drunken = events(importer.importEvents(sourceUrl)).first { it.sourceId == "badehaus:drunken-swallows" }
            drunken.description.shouldNotBeNull()
            drunken.startTime shouldBe null
            drunken.promoters shouldHaveSize 0
        }

    @Test
    fun `keeps the genre read from the card's subtitle through the merge`() =
        runTest {
            // Subtitle "Alternative Metal, Nu Metal"; the detail page carries no genre.
            events(importer.importEvents(sourceUrl)).first { it.sourceId == "badehaus:20tokens" }.genre shouldBe "Alternative, Metal"
        }

    @Test
    fun `keeps the sold-out flag from the overview when the detail page is empty`() =
        runTest {
            // futurebae's detail page is stubbed empty, so the sold-out flag (a listing
            // CSS class) must survive from the overview through the merge.
            val soldOut = events(importer.importEvents(sourceUrl)).first { it.sourceId == "badehaus:futurebae" }
            soldOut.soldOut shouldBe true
            soldOut.eventType shouldBe EventType.CONCERT.name
        }

    @Test
    fun `keeps the relocated status from the overview through the merge`() =
        runTest {
            val relocated = events(importer.importEvents(sourceUrl)).first { it.sourceId == "badehaus:forager" }
            relocated.status shouldBe EventStatus.RELOCATED.name
        }

    // The card's VERLEGT class also covers a date move; the detail page's notice wins (#1578).
    @Test
    fun `lets the detail page turn a VERLEGT card into a postponement`() =
        runTest {
            val foragerUrl = "https://badehaus-berlin.com/events/forager/"
            stubFetcher(foragerUrl to "badehaus/badehaus-detail-postponed.html", fetcher = htmlFetcher)

            val postponed = events(importer.importEvents(sourceUrl)).first { it.sourceId == "badehaus:forager" }
            postponed.status shouldBe EventStatus.POSTPONED.name
            postponed.statusNote shouldBe "Das Konzert wurde auf den 27.02.2027 verschoben;"
        }

    // The card infers CONCERT and mints the title as the act; the page's category says Party (#1950).
    @Test
    fun `lets the detail page's category retype the night and drop the title as an act`() =
        runTest {
            val before = events(importer.importEvents(sourceUrl)).first { it.sourceId == "badehaus:futurebae" }
            before.eventType shouldBe EventType.CONCERT.name
            before.artists.map { it.name } shouldNotBe emptyList<String>()

            stubFetcher(futurebaeUrl to "badehaus/badehaus-detail-party-twelve-hour.html", fetcher = htmlFetcher)

            val after = events(importer.importEvents(sourceUrl)).first { it.sourceId == "badehaus:futurebae" }
            after.eventType shouldBe EventType.PARTY.name
            after.artists shouldHaveSize 0
        }

    // Event 12434: the subtitle repeats the night's name and lists its acts after "feat"; the title billed itself as the act.
    @Test
    fun `bills the acts a night's subtitle lists after feat, not the night's name`() =
        runTest {
            events(importNight("Mehr Als Musik Clubshow", "FREE Mehr Als Musik &#8211; Clubshow feat Joppe, Amelie, Ciez und JonE"))
                .single()
                .artists
                .map { it.name } shouldBe listOf("Joppe", "Amelie", "Ciez", "JonE")
        }

    @Test
    fun `keeps the title's act when feat follows another name`() =
        runTest {
            events(importNight("Sollowege", "Butterwegge Solo feat Max Kupke")).single().artists.map { it.name } shouldBe listOf("Sollowege")
        }

    // Event 13315: the subtitle lists the night's acts after "Live:"; the title is the night's name.
    @Test
    fun `bills the acts a concert's subtitle lists after Live`() =
        runTest {
            events(importNight("Unholy Alliance Vol. IX", "Live: Prophets of the Rising Dead, My Sundown"))
                .single()
                .artists
                .map { it.name } shouldBe listOf("Prophets of the Rising Dead", "My Sundown")
        }

    // Event 15660: the style after the `|` is not an act.
    @Test
    fun `ends the Live list at the bar before the style`() =
        runTest {
            events(importNight("Metal Workout Vol. 1: How to run in circles", "Live: 4Oceans, OakHeart, Reflected Shadow | Metalcore, Hardcore"))
                .single()
                .artists
                .map { it.name } shouldBe listOf("4Oceans", "OakHeart", "Reflected Shadow")
        }

    // Event 13319: the page files the night under Concert, which billed the night's name as the act.
    @Test
    fun `bills nobody for a concert titled as a night whose subtitle lists no acts`() =
        runTest {
            events(importNight("Berlin Rap Night &amp; Friends", "Berlins beste Rap newcomer:innen")).single().artists shouldHaveSize 0
        }

    // Event 15661: the tour name billed `Silla & Friends` as the act (#5764).
    @Test
    fun `bills a concert's act without its Friends tail`() =
        runTest {
            events(importNight("Silla &amp; Friends", "Tour 2027")).single().artists.map { it.name } shouldBe listOf("Silla")
            events(importNight("Silla + Friends", "Tour 2027")).single().artists.map { it.name } shouldBe listOf("Silla")
        }

    // The series name stays whole, so the stop list still drops it; a stripped `ROCKSTAR GIRL` would bill as an act.
    @Test
    fun `keeps a name that ends in Friends without a join`() =
        runTest {
            events(importNight("ROCKSTAR GIRLFRIENDS", "Indie Pop")).single().artists shouldHaveSize 0
        }

    /** Imports one card with [title] and [subtitle] whose page is categorised Concert. */
    private suspend fun importNight(
        title: String,
        subtitle: String
    ): ImportResult {
        val url = "https://badehaus-berlin.com/events/night/"
        val card =
            """
            <div><div class="eventlistimg"><a href="$url"><img src="https://badehaus-berlin.com/p.jpg"/></a></div>
              <div class="nomargin"><p class="eventinfo">Do. 03.12.2026 | 19:00 UHR</p>
                <h2><a href="$url">$title</a></h2><p>$subtitle</p></div></div>
            """.trimIndent()
        val page =
            """
            <div class="post-meta"><a href="https://badehaus-berlin.com/events/categories/concert/" rel="category tag">Concert</a></div>
            <div class="em-event-single"><h3>Do. 03.12.2026 | 19:00 UHR</h3><h1>$title</h1></div>
            """.trimIndent()
        coEvery { htmlFetcher.fetch(sourceUrl, any(), any()) } returns FetchResult.Success(Jsoup.parse(card, sourceUrl), null, null)
        coEvery { htmlFetcher.fetchDocument(url) } returns Jsoup.parse(page, url)
        return importer.importEvents(sourceUrl)
    }

    // The venue files a dance workshop under Interactive, out of scope (EVENT_SCOPE.md §3.2, #5608); the stale cleanup takes its stored row.
    @Test
    fun `drops an event whose page is categorised Interactive`() =
        runTest {
            stubFetcher(futurebaeUrl to "badehaus/badehaus-detail-interactive.html", fetcher = htmlFetcher)

            val events = events(importer.importEvents(sourceUrl))
            events.none { it.sourceId == "badehaus:futurebae" } shouldBe true
            events.single { it.sourceId == "badehaus:drunken-swallows" }.eventType shouldBe EventType.CONCERT.name
        }

    @Test
    fun `logs an unknown category with the page's URL and keeps the card's type`() =
        runTest {
            val page = fixtureDocument("badehaus/badehaus-detail-interactive.html", futurebaeUrl)
            page.selectFirst(".post-meta a[rel~=category]").shouldNotBeNull().text("Lecture")
            coEvery { htmlFetcher.fetchDocument(futurebaeUrl) } returns page

            val logger = LoggerFactory.getLogger(BadehausDetailPageScraper::class.java) as Logger
            val appender = ListAppender<ILoggingEvent>().apply { start() }
            logger.addAppender(appender)
            val event =
                try {
                    events(importer.importEvents(sourceUrl)).first { it.sourceId == "badehaus:futurebae" }
                } finally {
                    logger.detachAppender(appender)
                    appender.stop()
                }

            event.eventType shouldBe EventType.CONCERT.name
            appender.list.single { it.level == Level.WARN }.mdcPropertyMap[LogFields.URL] shouldBe futurebaeUrl
        }
}
