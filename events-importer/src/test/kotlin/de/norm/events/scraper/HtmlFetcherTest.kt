package de.norm.events.scraper

import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.kotest.matchers.types.shouldBeInstanceOf
import io.netty.handler.codec.compression.DecompressionException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okio.Buffer
import okio.GzipSink
import okio.buffer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import org.springframework.web.reactive.function.client.WebClient
import ch.qos.logback.classic.Level as LogbackLevel

/**
 * Tests for [HtmlFetcher] that exercise the real Spring [WebClient] request
 * pipeline against a local [MockWebServer]. Verifies URL handling, conditional
 * requests and error propagation end to end — no HTTP mocking of the client.
 */
class HtmlFetcherTest {
    private lateinit var server: MockWebServer

    private val fetcher: HtmlFetcher by lazy {
        HtmlFetcher(
            // The real shared bean, built from the production config — no politeness delay so
            // tests aren't slowed by the per-host throttle.
            webClient = testScraperWebClient(),
            ioDispatcher = Dispatchers.IO
        )
    }

    @BeforeEach
    fun startServer() {
        server = MockWebServer()
        server.start()
    }

    @AfterEach
    fun stopServer() {
        server.close()
    }

    /** Base URL of the mock server without a trailing slash, e.g. `http://localhost:12345`. */
    private fun baseUrl(): String = server.url("/").toString().trimEnd('/')

    @Nested
    inner class PreEncodedUrls {
        // The exact slug from the Badehaus regression: an already percent-encoded Arabic
        // title. Passing it as a WebClient URI *template* would re-encode the '%' signs
        // (%d8 -> %25d8), double-encoding the path into a 404 on the origin server.
        private val encodedPath =
            "/events/sahra-party-%d8%ad%d9%81%d9%84%d8%a9-%d8%b3%d9%87%d8%b1%d8%a9-pride-of-arab-women/"

        @Test
        fun `fetchDocument sends an already-encoded path verbatim without double-encoding`() =
            runTest {
                server.enqueue(
                    MockResponse
                        .Builder()
                        .code(200)
                        .body("<html><body>ok</body></html>")
                        .build()
                )

                fetcher.fetchDocument(baseUrl() + encodedPath)

                val recorded = server.takeRequest()
                recorded.target shouldBe encodedPath
                // Guards against the regression specifically: no '%' was re-escaped to '%25'.
                recorded.target shouldNotContain "%25"
            }

        @Test
        fun `fetch sends an already-encoded path verbatim without double-encoding`() =
            runTest {
                server.enqueue(
                    MockResponse
                        .Builder()
                        .code(200)
                        .body("<html><body>ok</body></html>")
                        .build()
                )

                fetcher.fetch(baseUrl() + encodedPath)

                val recorded = server.takeRequest()
                recorded.target shouldBe encodedPath
                recorded.target shouldNotContain "%25"
            }
    }

    @Nested
    inner class Cookies {
        @Test
        fun `fetch sends the cookies a gated source needs, and none when there are none`() =
            runTest {
                repeat(2) {
                    server.enqueue(
                        MockResponse
                            .Builder()
                            .code(200)
                            .body("<html><body>ok</body></html>")
                            .build()
                    )
                }

                fetcher.fetch(baseUrl() + "/dates", cookies = mapOf("rosa_age_ok" to "1"))
                server.takeRequest().headers["Cookie"] shouldBe "rosa_age_ok=1"

                // The default has to stay a request that carries nothing: every other venue uses it.
                fetcher.fetch(baseUrl() + "/dates")
                server.takeRequest().headers["Cookie"].shouldBeNull()
            }
    }

    @Nested
    inner class RawBodyFetching {
        @Test
        fun `fetchHtml returns the response body verbatim`() =
            runTest {
                val body = "<html><body>ok</body></html>"
                server.enqueue(
                    MockResponse
                        .Builder()
                        .code(200)
                        .body(body)
                        .build()
                )

                fetcher.fetchHtml(baseUrl() + "/page") shouldBe body
            }
    }

    /**
     * Uber Arena's server gzips the body whatever `Accept-Encoding` says (#1542). A client that
     * does not decode hands Jsoup the compressed bytes, which parse to a document with no rows —
     * a run that reports SUCCESS with 0 events, every time, with nothing in the log to say why.
     */
    @Nested
    inner class ContentEncoding {
        private val page = "<html><body><div data-category=\"concert\">Rammstein</div></body></html>"

        private fun gzipped(text: String): Buffer =
            Buffer().also { buffer ->
                GzipSink(buffer).buffer().use { it.writeUtf8(text) }
            }

        @Test
        fun `fetch decodes a gzip body the server sent unasked`() =
            runTest {
                server.enqueue(
                    MockResponse
                        .Builder()
                        .code(200)
                        .addHeader("Content-Type", "text/html; charset=UTF-8")
                        .addHeader("Content-Encoding", "gzip")
                        .body(gzipped(page))
                        .build()
                )

                val result = fetcher.fetch(baseUrl() + "/events/all").shouldBeInstanceOf<FetchResult.Success>()
                result.document.select("div[data-category]").size shouldBe 1
                result.document.text() shouldContain "Rammstein"
            }

        @Test
        fun `fetch asks for gzip and nothing else, so no host sees a change from the Brotli decoder`() =
            runTest {
                server.enqueue(
                    MockResponse
                        .Builder()
                        .code(200)
                        .body(page)
                        .build()
                )

                fetcher.fetch(baseUrl() + "/events/all")

                // Reactor Netty adds `br` only when the native brotli4j is on the classpath, and it is not (#5931).
                server.takeRequest().headers["Accept-Encoding"] shouldBe "gzip"
            }
    }

    /**
     * Uber Arena answers `Content-Encoding: br` whatever `Accept-Encoding` says, `identity` included, and Reactor Netty
     * does not decode Brotli. The importer parsed the compressed bytes as HTML and found 0 rows (#5931).
     */
    @Nested
    inner class Brotli {
        private lateinit var appender: ListAppender<ILoggingEvent>
        private val filterLogger = LoggerFactory.getLogger(ContentDecodingFilter::class.java) as Logger

        @BeforeEach
        fun attachAppender() {
            appender = ListAppender<ILoggingEvent>().apply { start() }
            filterLogger.addAppender(appender)
        }

        @AfterEach
        fun detachAppender() {
            filterLogger.detachAppender(appender)
            appender.stop()
        }

        private fun encoded(
            encoding: String,
            code: Int = 200
        ): MockResponse =
            MockResponse
                .Builder()
                .code(code)
                .addHeader("Content-Type", "text/html; charset=UTF-8")
                .addHeader("Content-Encoding", encoding)
                .body(BrotliBody.PAGE.text)
                .build()

        @Test
        fun `fetch decodes a br body the server sent unasked`() =
            runTest {
                server.enqueue(BrotliBody.PAGE.response())

                val result = fetcher.fetch(baseUrl() + "/events/all").shouldBeInstanceOf<FetchResult.Success>()

                result.document.select("div[data-category]").size shouldBe 1
                result.document.text() shouldContain "Rammstein"
            }

        @Test
        fun `fetch decodes a br body sent to its retry with Accept-Encoding identity`() =
            runTest {
                server.enqueue(encoded("gzip"))
                server.enqueue(BrotliBody.PAGE.response())

                val result = fetcher.fetch(baseUrl() + "/events/all").shouldBeInstanceOf<FetchResult.Success>()

                result.document.select("div[data-category]").size shouldBe 1
                server.takeRequest()
                server.takeRequest().headers["Accept-Encoding"] shouldBe "identity"
            }

        @Test
        fun `fetchDocument and fetchHtml decode a br body`() =
            runTest {
                repeat(2) { server.enqueue(BrotliBody.PAGE.response()) }

                fetcher.fetchDocument(baseUrl() + "/event/1").text() shouldContain "Rammstein"
                fetcher.fetchHtml(baseUrl() + "/event/1") shouldBe BrotliBody.PAGE.text
            }

        @Test
        fun `a body that is not Brotli under a br header is retried with Accept-Encoding identity`() =
            runTest {
                server.enqueue(encoded("br"))
                server.enqueue(
                    MockResponse
                        .Builder()
                        .code(200)
                        .addHeader("Content-Type", "text/html; charset=UTF-8")
                        .body(BrotliBody.PAGE.text)
                        .build()
                )

                fetcher.fetchDocument(baseUrl() + "/event/1").text() shouldContain "Rammstein"
                server.takeRequest()
                server.takeRequest().headers["Accept-Encoding"] shouldBe "identity"
            }

        @Test
        fun `a 304 under a br header is not modified`() =
            runTest {
                server.enqueue(
                    MockResponse
                        .Builder()
                        .code(304)
                        .addHeader("Content-Encoding", "br")
                        .build()
                )

                fetcher.fetch(baseUrl() + "/events/all", etag = "\"v1\"") shouldBe FetchResult.NotModified
            }

        @Test
        fun `a body under an encoding the importer cannot decode fails the fetch with a WARN, and is not parsed`() =
            runTest {
                server.enqueue(encoded("zstd"))

                val failure = shouldThrow<UnsupportedContentEncodingException> { fetcher.fetch(baseUrl() + "/events/all") }

                failure.message!! shouldContain "zstd"
                // Not retried with `identity`: Uber Arena ignored it, and the next scheduled run asks again.
                server.requestCount shouldBe 1
                val warning = appender.list.single { it.level == LogbackLevel.WARN }
                warning.formattedMessage shouldContain "localhost"
                warning.formattedMessage shouldContain "zstd"
            }

        @Test
        fun `an HTTP error under an encoding the importer cannot decode is an HTTP error`() =
            runTest {
                server.enqueue(encoded("zstd", code = 503))

                shouldThrow<HttpFetchException> { fetcher.fetchDocument(baseUrl() + "/event/1") }.statusCode shouldBe 503
                appender.list.none { it.level == LogbackLevel.WARN } shouldBe true
            }
    }

    /**
     * Zimmer 16's page cache sometimes answers a plain body under `Content-Encoding: gzip`, and the decoder
     * throws (#3962). The fetcher asks once more for `identity`, and says so at WARN.
     */
    @Nested
    inner class UndecodableBody {
        private val page = "<html><body><div class=\"card\">Kasper</div></body></html>"
        private lateinit var appender: ListAppender<ILoggingEvent>
        private val fetcherLogger = LoggerFactory.getLogger(HtmlFetcher::class.java) as Logger

        @BeforeEach
        fun attachAppender() {
            appender = ListAppender<ILoggingEvent>().apply { start() }
            fetcherLogger.addAppender(appender)
        }

        @AfterEach
        fun detachAppender() {
            fetcherLogger.detachAppender(appender)
            appender.stop()
        }

        private fun plainUnderGzipHeader(): MockResponse =
            MockResponse
                .Builder()
                .code(200)
                .addHeader("Content-Type", "text/html; charset=UTF-8")
                .addHeader("Content-Encoding", "gzip")
                .body(page)
                .build()

        private fun plain(): MockResponse =
            MockResponse
                .Builder()
                .code(200)
                .addHeader("Content-Type", "text/html; charset=UTF-8")
                .body(page)
                .build()

        @Test
        fun `fetch retries a plain body under a gzip header with Accept-Encoding identity`() =
            runTest {
                server.enqueue(plainUnderGzipHeader())
                server.enqueue(plain())

                val result = fetcher.fetch(baseUrl() + "/programm/", etag = "\"v1\"")

                result.shouldBeInstanceOf<FetchResult.Success>().document.text() shouldContain "Kasper"
                server.takeRequest().headers["Accept-Encoding"]!! shouldContain "gzip"
                val retry = server.takeRequest()
                retry.headers["Accept-Encoding"] shouldBe "identity"
                // The retry is the same request: a conditional fetch stays conditional.
                retry.headers["If-None-Match"] shouldBe "\"v1\""
                val warning = appender.list.single { it.level == LogbackLevel.WARN }
                warning.formattedMessage shouldContain "localhost"
                warning.throwableProxy.shouldNotBeNull()
            }

        @Test
        fun `fetchDocument and postForm retry the same way`() =
            runTest {
                repeat(2) {
                    server.enqueue(plainUnderGzipHeader())
                    server.enqueue(plain())
                }

                fetcher.fetchDocument(baseUrl() + "/programm/").text() shouldContain "Kasper"
                server.takeRequest()
                server.takeRequest().headers["Accept-Encoding"] shouldBe "identity"

                fetcher.postForm(baseUrl() + "/wp-admin/admin-ajax.php", mapOf("paged" to "2")) shouldContain "Kasper"
                server.takeRequest()
                val retry = server.takeRequest()
                retry.headers["Accept-Encoding"] shouldBe "identity"
                // The form is sent again with the retry, not only the first time.
                retry.body!!.utf8() shouldBe "paged=2"
            }

        @Test
        fun `a second undecodable body fails the fetch, after one retry`() =
            runTest {
                server.enqueue(plainUnderGzipHeader())
                server.enqueue(plainUnderGzipHeader())
                server.enqueue(plain())

                val failure = shouldThrow<Exception> { fetcher.fetchDocument(baseUrl() + "/programm/") }
                generateSequence<Throwable>(failure) { it.cause }.any { it is DecompressionException } shouldBe true
                server.requestCount shouldBe 2
            }

        @Test
        fun `an HTTP error is not retried`() =
            runTest {
                server.enqueue(MockResponse.Builder().code(500).build())
                server.enqueue(plain())

                shouldThrow<HttpFetchException> { fetcher.fetchDocument(baseUrl() + "/programm/") }
                server.requestCount shouldBe 1
                appender.list.none { it.level == LogbackLevel.WARN } shouldBe true
            }
    }

    @Nested
    inner class CharacterEncoding {
        /** "Eddie & die Bäänd - freie Bühne" — umlauts a naive UTF-8 decode of Latin-1 bytes would destroy. */
        private val germanTitle = "Eddie & die Bäänd - freie Bühne"

        private fun latin1Page(metaCharset: String) =
            Buffer().write(
                """<html><head><meta http-equiv="Content-Type" content="text/html; charset=$metaCharset">""".toByteArray() +
                    "</head><body><h1>$germanTitle</h1></body></html>".toByteArray(Charsets.ISO_8859_1)
            )

        @Test
        fun `fetch decodes a Latin-1 page declared only by its meta tag`() =
            runTest {
                // The retro Arcanoa host sends "Content-Type: text/html" with no charset parameter,
                // so the encoding is knowable only from the document's own meta tag.
                server.enqueue(
                    MockResponse
                        .Builder()
                        .code(200)
                        .setHeader("Content-Type", "text/html")
                        .body(latin1Page("iso-8859-1"))
                        .build()
                )

                val result = fetcher.fetch(baseUrl() + "/veranst.htm")

                result.shouldBeInstanceOf<FetchResult.Success>()
                result.document.selectFirst("h1")!!.text() shouldBe germanTitle
            }

        @Test
        fun `fetch prefers the Content-Type charset over the meta tag`() =
            runTest {
                // A stale meta tag must not override what the server actually declares.
                server.enqueue(
                    MockResponse
                        .Builder()
                        .code(200)
                        .setHeader("Content-Type", "text/html; charset=ISO-8859-1")
                        .body(latin1Page("utf-8"))
                        .build()
                )

                val result = fetcher.fetch(baseUrl() + "/veranst.htm")

                result.shouldBeInstanceOf<FetchResult.Success>()
                result.document.selectFirst("h1")!!.text() shouldBe germanTitle
            }

        @Test
        fun `fetchDocument decodes a Latin-1 page declared only by its meta tag`() =
            runTest {
                server.enqueue(
                    MockResponse
                        .Builder()
                        .code(200)
                        .setHeader("Content-Type", "text/html")
                        .body(latin1Page("iso-8859-1"))
                        .build()
                )

                val document = fetcher.fetchDocument(baseUrl() + "/veranst.htm")

                document.selectFirst("h1")!!.text() shouldBe germanTitle
            }
    }

    @Nested
    inner class FormPost {
        @Test
        fun `postForm sends the fields form-encoded and returns the answer decoded`() =
            runTest {
                server.enqueue(
                    MockResponse
                        .Builder()
                        .code(200)
                        .addHeader("Content-Type", "text/html; charset=UTF-8")
                        .body("<a class=\"event-item\">Björk</a>")
                        .build()
                )

                val html = fetcher.postForm(baseUrl() + "/wp-admin/admin-ajax.php", mapOf("action" to "load_events", "paged" to "2", "type" to "upcoming"))

                html shouldBe "<a class=\"event-item\">Björk</a>"
                val recorded = server.takeRequest()
                recorded.method shouldBe "POST"
                recorded.target shouldBe "/wp-admin/admin-ajax.php"
                recorded.headers["Content-Type"]!! shouldContain "application/x-www-form-urlencoded"
                recorded.body!!.utf8() shouldBe "action=load_events&paged=2&type=upcoming"
            }

        @Test
        fun `postForm throws HttpFetchException on a server error, so an error page is never parsed`() =
            runTest {
                server.enqueue(MockResponse.Builder().code(503).build())

                shouldThrow<HttpFetchException> { fetcher.postForm(baseUrl() + "/wp-admin/admin-ajax.php", mapOf("paged" to "2")) }
                    .message!! shouldContain "HTTP 503"
            }
    }

    @Nested
    inner class TurboFrame {
        @Test
        fun `fetchTurboFrame names the frame in the Turbo-Frame header and parses the answer`() =
            runTest {
                server.enqueue(
                    MockResponse
                        .Builder()
                        .code(200)
                        .addHeader("Content-Type", "text/html; charset=UTF-8")
                        .body("<turbo-frame id=\"tickets\"><div class=\"col\">Allstars</div></turbo-frame>")
                        .build()
                )

                val document = fetcher.fetchTurboFrame(baseUrl() + "/catalog/tickets?page=2", "tickets")

                document.selectFirst("turbo-frame#tickets .col")!!.text() shouldBe "Allstars"
                val recorded = server.takeRequest()
                recorded.target shouldBe "/catalog/tickets?page=2"
                recorded.headers["Turbo-Frame"] shouldBe "tickets"
            }
    }

    @Nested
    inner class Frame {
        @Test
        fun `fetchFrame asks for the page as an iframe and parses the answer`() =
            runTest {
                server.enqueue(
                    MockResponse
                        .Builder()
                        .code(200)
                        .addHeader("Content-Type", "text/html; charset=UTF-8")
                        .body("<div class=\"cal\"><h2>December <span>2026</span></h2></div>")
                        .build()
                )

                val document = fetcher.fetchFrame(baseUrl() + "/_assets/remote/embed/codelet/abc/index.html")

                document.selectFirst(".cal h2")!!.text() shouldBe "December 2026"
                server.takeRequest().headers["Sec-Fetch-Dest"] shouldBe "iframe"
            }
    }

    @Nested
    inner class ErrorHandling {
        @Test
        fun `fetchHtml throws HttpFetchException on a 404`() =
            runTest {
                server.enqueue(MockResponse.Builder().code(404).build())

                val url = baseUrl() + "/missing"
                val exception =
                    shouldThrow<HttpFetchException> {
                        fetcher.fetchHtml(url)
                    }

                exception.message!! shouldContain "HTTP 404"
                exception.message!! shouldContain url
            }
    }
}

/**
 * The production scraper client minus [RobotsTxtFilter].
 *
 * The filter is covered by its own test. Including it here would put a `robots.txt` round trip in
 * front of every request, and these tests assert the request the fetcher itself made — against a
 * [MockWebServer] that answers whatever was enqueued next.
 *
 * No politeness delay, so the per-host throttle does not slow the suite down.
 */
private fun testScraperWebClient(): WebClient {
    val properties = ScraperProperties(politeDelayMillis = 0)
    val config = ScraperHttpClientConfig()
    return config.scraperBaseWebClient(
        webClientBuilder = WebClient.builder(),
        scraperProperties = properties,
        connectionProvider = config.scraperConnectionProvider(properties),
        throttle = config.perHostThrottlingFilter(properties),
        redirectGuard = { null },
        ioDispatcher = Dispatchers.IO
    )
}
