package de.norm.events.scraper

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.jsoup.Jsoup
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import java.time.LocalDate

/** Unit tests for [withEventPageOrFlagged], [readEventPage] and [enrichFromSharedPages], the one failure path for an event page. */
class EventPageTest {
    private val htmlFetcher: HtmlFetcher = mockk()
    private val event =
        ScrapedEvent(
            title = "Late Night Jazz",
            eventDate = LocalDate.of(2026, 10, 9),
            sourceUrl = "https://venue.example/events/late-night-jazz",
            sourceId = "venue:late-night-jazz"
        )
    private val appender = ListAppender<ILoggingEvent>()
    private val root = LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME) as Logger

    @BeforeEach
    fun attachAppender() {
        appender.start()
        root.addAppender(appender)
    }

    @AfterEach
    fun detachAppender() {
        root.detachAppender(appender)
        appender.stop()
    }

    private fun warnings() = appender.list.filter { it.level == Level.WARN }

    private fun stubPage(html: String) {
        coEvery { htmlFetcher.fetchDocument(event.sourceUrl) } returns Jsoup.parse(html, event.sourceUrl)
    }

    @Test
    fun `returns the enriched event when the page parses`() =
        runTest {
            stubPage("<p>A blurb</p>")

            val result = withEventPageOrFlagged(htmlFetcher::fetchDocument, event) { event.copy(description = it.selectFirst("p")?.text()) }

            result.description shouldBe "A blurb"
            result.detailUnavailable shouldBe false
            warnings().shouldBeEmpty()
        }

    @Test
    fun `flags the listing row and logs one WARN with url and source id when the fetch fails`() =
        runTest {
            coEvery { htmlFetcher.fetchDocument(event.sourceUrl) } throws RuntimeException("boom")

            val result = withEventPageOrFlagged(htmlFetcher::fetchDocument, event) { event.copy(description = "never") }

            result shouldBe event.copy(detailUnavailable = true)
            warnings() shouldHaveSize 1
            val payload = warnings().single().keyValuePairs.associate { it.key to it.value }
            payload shouldBe mapOf(LogFields.URL to event.sourceUrl, LogFields.EVENT_SOURCE_ID to event.sourceId)
            warnings().single().throwableProxy.message shouldBe "boom"
        }

    @Test
    fun `flags the listing row without a WARN when the page parses to nothing`() =
        runTest {
            stubPage("<p></p>")

            val result = withEventPageOrFlagged(htmlFetcher::fetchDocument, event) { null }

            result shouldBe event.copy(detailUnavailable = true)
            warnings().shouldBeEmpty()
        }

    @Test
    fun `flags the listing row when the parser throws`() =
        runTest {
            stubPage("<p></p>")

            val result = withEventPageOrFlagged(htmlFetcher::fetchDocument, event) { error("unexpected markup") }

            result shouldBe event.copy(detailUnavailable = true)
            warnings() shouldHaveSize 1
        }

    @Test
    fun `parses inside the page scope, so a parser's own line names the page`() =
        runTest {
            stubPage("<p></p>")

            readEventPage(htmlFetcher::fetchDocument, event) { LoggerFactory.getLogger(javaClass).warn("parsing") }

            appender.list.single { it.formattedMessage == "parsing" }.mdcPropertyMap[LogFields.URL] shouldBe event.sourceUrl
        }

    @Test
    fun `returns null from readEventPage when the fetch fails`() =
        runTest {
            coEvery { htmlFetcher.fetchDocument(event.sourceUrl) } throws RuntimeException("boom")

            readEventPage(htmlFetcher::fetchDocument, event) { "parsed" }.shouldBeNull()
        }

    private val otherPage = "https://venue.example/events/matinee"
    private val evening = event.copy(sourceId = "venue:late-night-jazz/evening")
    private val matinee = event.copy(sourceId = "venue:matinee", sourceUrl = otherPage)

    private suspend fun enrich(
        vararg events: ScrapedEvent,
        pageOwns: Set<ScrapedField> = emptySet()
    ) = enrichFromSharedPages(
        htmlFetcher::fetchDocument,
        events.toList(),
        { it.selectFirst("p")?.text() },
        { blurb, row -> row.copy(description = blurb) },
        pageOwns = pageOwns
    )

    @Test
    fun `reads each shared page once and applies it to every row that links it`() =
        runTest {
            stubPage("<p>A blurb</p>")
            coEvery { htmlFetcher.fetchDocument(otherPage) } returns Jsoup.parse("<p>Another</p>", otherPage)

            val result = enrich(event, evening, matinee)

            result.map { it.description } shouldBe listOf("A blurb", "A blurb", "Another")
            result.map { it.detailUnavailable } shouldBe listOf(false, false, false)
            coVerify(exactly = 1) { htmlFetcher.fetchDocument(event.sourceUrl) }
        }

    @Test
    fun `flags every row of a failed shared page, and only those`() =
        runTest {
            coEvery { htmlFetcher.fetchDocument(event.sourceUrl) } throws RuntimeException("boom")
            coEvery { htmlFetcher.fetchDocument(otherPage) } returns Jsoup.parse("<p>Another</p>", otherPage)

            val result = enrich(event, evening, matinee, pageOwns = setOf(ScrapedField.IMAGE))

            result shouldBe
                listOf(
                    event.copy(detailUnavailable = true, detailPageOwns = setOf(ScrapedField.IMAGE)),
                    evening.copy(detailUnavailable = true, detailPageOwns = setOf(ScrapedField.IMAGE)),
                    matinee.copy(description = "Another")
                )
            warnings() shouldHaveSize 1
        }

    @Test
    fun `flags the rows of a shared page that parses to nothing`() =
        runTest {
            stubPage("<div></div>")

            enrich(event, evening).map { it.detailUnavailable } shouldBe listOf(true, true)
        }

    @Test
    fun `drops every row of a shared page that files the production as out of scope, and only those`() =
        runTest {
            stubPage("<p>Workshop</p>")
            coEvery { htmlFetcher.fetchDocument(otherPage) } returns Jsoup.parse("<p>Another</p>", otherPage)

            val result =
                enrichFromSharedPages(
                    htmlFetcher::fetchDocument,
                    listOf(event, evening, matinee),
                    { it.selectFirst("p")?.text() },
                    { blurb, row -> row.copy(description = blurb).takeUnless { blurb == "Workshop" } }
                )

            result shouldBe listOf(matinee.copy(description = "Another"))
        }

    @Test
    fun `groups rows by the given key rather than the page url`() =
        runTest {
            stubPage("<p>A blurb</p>")
            val sameShowElsewhere = matinee.copy(title = event.title)

            val result =
                enrichFromSharedPages(
                    htmlFetcher::fetchDocument,
                    listOf(event, sameShowElsewhere),
                    { it.selectFirst("p")?.text() },
                    { blurb, row -> row.copy(description = blurb) },
                    key = ScrapedEvent::title
                )

            result.map { it.description } shouldBe listOf("A blurb", "A blurb")
            coVerify(exactly = 0) { htmlFetcher.fetchDocument(otherPage) }
        }
}
