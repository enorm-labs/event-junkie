package de.norm.events.scraper.radar

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import de.norm.events.scraper.ApiClient
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.HttpFetchException
import de.norm.events.scraper.LogFields
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.longs.shouldBeGreaterThanOrEqual
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.mockk.coEvery
import io.mockk.mockk
import io.netty.handler.timeout.ReadTimeoutException
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpMethod
import org.springframework.web.reactive.function.client.WebClientRequestException
import java.net.URI

/** The timeout line of [RadarGroupImporter] (#6049), and the response radar cut short (#7190). */
class RadarGroupImporterTest {
    private val apiClient: ApiClient = mockk()
    private val importer =
        object : RadarGroupImporter(apiClient) {
            override val eventSource = EventSource.BAIZ
            override val venueName = "Baiz"
        }
    private val url = "https://radar.squat.net/api/1.2/search/events.json?facets%5Bgroup%5D%5B%5D=1609&limit=500"
    private val appender = ListAppender<ILoggingEvent>()
    private val logger = LoggerFactory.getLogger(RadarGroupImporter::class.java) as Logger

    @BeforeEach
    fun attach() {
        appender.start()
        logger.addAppender(appender)
    }

    @AfterEach
    fun detach() {
        logger.detachAppender(appender)
    }

    @Test
    fun `logs the elapsed time of a call that timed out, and rethrows`() =
        runTest {
            // WebClient wraps Netty's read timeout, as on the cluster.
            val timeout = WebClientRequestException(ReadTimeoutException.INSTANCE, HttpMethod.GET, URI.create(url), HttpHeaders())
            coEvery { apiClient.fetchJson(url) } throws timeout

            shouldThrow<WebClientRequestException> { importer.importEvents(url) } shouldBe timeout

            val line = appender.list.single()
            line.level shouldBe Level.WARN
            line.formattedMessage shouldBe "Baiz radar call timed out"
            line.throwableProxy.className shouldBe WebClientRequestException::class.java.name
            val payload = line.keyValuePairs.associate { it.key to it.value }
            payload[LogFields.URL] shouldBe url
            payload[LogFields.ELAPSED_MS].shouldBeInstanceOf<Long>() shouldBeGreaterThanOrEqual 0L
        }

    @Test
    fun `logs nothing of its own for a failure that is not a timeout`() =
        runTest {
            coEvery { apiClient.fetchJson(url) } throws HttpFetchException(502, url)

            shouldThrow<HttpFetchException> { importer.importEvents(url) }

            appender.list.shouldBeEmpty()
        }

    @Test
    fun `fails a response whose count exceeds its rows, and returns no event`() =
        runTest {
            // radar ignored the group facet and answered its whole search (#7190).
            coEvery { apiClient.fetchJson(url) } returns response(count = 4167)

            val failure = shouldThrow<IllegalStateException> { importer.importEvents(url) }

            val message = "Baiz radar response holds 1 of 4167 rows: radar ignored the group facet, so nothing is imported"
            failure.message shouldBe message
            val line = appender.list.single()
            line.level shouldBe Level.WARN
            line.formattedMessage shouldBe message
        }

    private fun response(count: Int) =
        """
        {"count": $count, "result": {"4711": {
          "url": "https://radar.squat.net/en/event/berlin/baiz/2026-12-23/konzert",
          "title": "Konzert",
          "date_time": [{"time_start": "2026-12-23T20:00:00+01:00"}],
          "category": [{"name": "music/concert"}]
        }}}
        """.trimIndent()
}
