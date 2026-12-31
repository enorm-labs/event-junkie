package de.norm.events.image

import de.norm.events.scraper.PLAIN_SCRAPER_USER_AGENT
import de.norm.events.scraper.RobotsDisallowedException
import de.norm.events.scraper.RobotsRulesCache
import de.norm.events.scraper.ScraperHttpClientConfig
import de.norm.events.scraper.ScraperProperties
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okio.Buffer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.web.reactive.function.client.WebClient
import reactor.core.publisher.Mono
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.URI
import java.util.Locale
import javax.imageio.ImageIO

/**
 * [ImageFetcher] against a real [WebClient] and a local HTTP server.
 *
 * **The limits here are security controls, not tuning** (ADR-019 §4). The bytes come from a venue we
 * do not control, so each assertion is a thing a hostile or merely broken response could do.
 *
 * The URL guard is stubbed permissive on purpose: [MockWebServer] listens on loopback, which
 * [ImageUrlValidator] refuses by design. That refusal has its own suite in [ImageUrlValidatorTest],
 * and asserting it twice here would only mean this file could never reach the code it is testing.
 */
class ImageFetcherTest {
    private lateinit var server: MockWebServer

    private fun fetcher(
        properties: ImageProperties = ImageProperties(fetchEnabled = true),
        plainUserAgentHosts: Set<String> = emptySet()
    ) = ImageFetcher(
        webClient = testWebClient(plainUserAgentHosts),
        ioDispatcher = Dispatchers.IO,
        validator = permissiveValidator(),
        properties = properties
    )

    /** Permits loopback, which the real guard refuses by design. See this class's KDoc. */
    private fun permissiveValidator() =
        object : ImageUrlValidator() {
            override fun reject(url: String): String? = null
        }

    @BeforeEach
    fun startServer() {
        server = MockWebServer()
        server.start()
    }

    @AfterEach
    fun stopServer() = server.close()

    @Test
    fun `describes a PNG it fetched`() =
        runTest {
            val png = pngBytes(width = 40, height = 25)
            server.enqueue(imageResponse(png, etag = "\"abc\""))

            val result = fetcher().fetch(url())

            result.shouldBeInstanceOf<ImageFetchResult.Success>()
            result.contentType shouldBe "image/png"
            result.width shouldBe 40
            result.height shouldBe 25
            result.byteSize shouldBe png.size.toLong()
            result.etag shouldBe "\"abc\""
            // The hash is the storage key from PR 4 onward, so it has to be of the bytes and
            // nothing else. Two events sharing a poster converge on one object because of this.
            result.contentHash shouldBe sha256Hex(png)
        }

    // Clärchens Ballhaus' WAF refused every poster under the shared User-Agent (#3825).
    @Test
    fun `sends the plain User-Agent to a host that needs it`() =
        runTest {
            server.enqueue(imageResponse(pngBytes(width = 4, height = 4)))

            fetcher(plainUserAgentHosts = setOf(server.hostName)).fetch(url())

            server.takeRequest().headers["User-Agent"] shouldBe PLAIN_SCRAPER_USER_AGENT
        }

    // The first URL passes the check, and the hop it redirects to must not (#5444). Through the client the
    // importer uses, whose redirect filter asks the real guard: only the local server's port is let through.
    @Test
    fun `refuses an image whose URL redirects to a private address`() =
        runTest {
            server.dispatcher =
                object : Dispatcher() {
                    override fun dispatch(request: RecordedRequest): MockResponse =
                        if (request.target == "/robots.txt") {
                            MockResponse
                                .Builder()
                                .code(200)
                                .body("User-agent: *\nAllow: /\n")
                                .build()
                        } else {
                            MockResponse
                                .Builder()
                                .code(302)
                                .addHeader("Location", "http://169.254.169.254/latest/meta-data/")
                                .build()
                        }
                }
            val fetcher =
                ImageFetcher(
                    webClient = redirectFollowingWebClient(permittedPort = server.port),
                    ioDispatcher = Dispatchers.IO,
                    validator = permissiveValidator(),
                    properties = ImageProperties(fetchEnabled = true)
                )

            val result = fetcher.fetch(url())

            result.shouldBeInstanceOf<ImageFetchResult.Rejected>()
            result.reason shouldBe "redirect refused: resolves to a blocked address"
            result.kind shouldBe ImageFailureKind.URL_REFUSED
        }

    @Test
    fun `refuses an SVG however it is labelled`() =
        runTest {
            // The stored-XSS case. An SVG served from our origin runs script in our origin, and the
            // venue controls the Content-Type header, so only the bytes can decide.
            val svg = """<svg xmlns="http://www.w3.org/2000/svg"><script>alert(1)</script></svg>""".toByteArray()
            server.enqueue(imageResponse(svg, contentType = "image/png"))

            val result = fetcher().fetch(url())

            result.shouldBeInstanceOf<ImageFetchResult.Rejected>()
            result.reason shouldContain "not an allowed image type"
            result.kind shouldBe ImageFailureKind.NOT_AN_IMAGE
        }

    @Test
    fun `refuses a body larger than the cap`() =
        runTest {
            server.enqueue(imageResponse(pngBytes(width = 200, height = 200)))

            val result = fetcher(ImageProperties(fetchEnabled = true, maxBytes = 64)).fetch(url())

            result.shouldBeInstanceOf<ImageFetchResult.Rejected>()
            result.reason shouldContain "bytes"
            result.kind shouldBe ImageFailureKind.TOO_LARGE
        }

    @Test
    fun `refuses more pixels than the cap allows`() =
        runTest {
            // A decompression bomb is small on the wire and enormous decoded, so the byte cap does
            // not catch it. The dimensions are read from the header without decoding.
            server.enqueue(imageResponse(pngBytes(width = 100, height = 100)))

            val result = fetcher(ImageProperties(fetchEnabled = true, maxPixels = 100)).fetch(url())

            result.shouldBeInstanceOf<ImageFetchResult.Rejected>()
            result.reason shouldContain "pixels"
            result.kind shouldBe ImageFailureKind.TOO_LARGE
        }

    @Test
    fun `reports 304 as unchanged rather than as a failure`() =
        runTest {
            server.enqueue(MockResponse.Builder().code(304).build())

            fetcher().fetch(url(), etag = "\"abc\"") shouldBe ImageFetchResult.NotModified
        }

    @Test
    fun `turns a 404 into a reason rather than an exception`() =
        runTest {
            // It has to become a negative-cache row. A throw here would stop the whole pass on one
            // dead link, and the link would be requested again the next night regardless.
            server.enqueue(MockResponse.Builder().code(404).build())

            val result = fetcher().fetch(url())

            result.shouldBeInstanceOf<ImageFetchResult.Rejected>()
            result.reason shouldContain "404"
            result.kind shouldBe ImageFailureKind.HTTP_ERROR
        }

    @Test
    fun `tells a 429 apart from every other refused status`() =
        runTest {
            server.enqueue(MockResponse.Builder().code(429).build())

            fetcher().fetch(url()) shouldBe ImageFetchResult.Rejected(ImageFailureKind.THROTTLED, THROTTLED_REASON)
        }

    @Test
    fun `maps a refusal of the URL guard to its kind, before any request`() =
        runTest {
            val kinds =
                listOf("malformed URL", "scheme is not http or https", "no host", "host does not resolve", "resolves to a blocked address")
                    .associateWith { reason ->
                        val validator =
                            object : ImageUrlValidator() {
                                override fun reject(url: String): String = reason
                            }
                        fetcherOver(WebClient.create(), validator).fetch(url()).shouldBeInstanceOf<ImageFetchResult.Rejected>().kind
                    }

            kinds.filterValues { it == ImageFailureKind.FETCH_FAILED }.keys shouldBe setOf("host does not resolve")
            kinds.values.toSet() shouldBe setOf(ImageFailureKind.FETCH_FAILED, ImageFailureKind.URL_REFUSED)
            server.requestCount shouldBe 0
        }

    @Test
    fun `maps a robots refusal to robots, thrown or wrapped, and any other fault to a failed fetch`() =
        runTest {
            val robots = RobotsDisallowedException(url(), robotsTxtUrl = null)

            kindOfFault(robots) shouldBe ImageFailureKind.ROBOTS
            kindOfFault(IllegalStateException(robots)) shouldBe ImageFailureKind.ROBOTS
            kindOfFault(IOException("Connection reset")) shouldBe ImageFailureKind.FETCH_FAILED
        }

    @Test
    fun `accepts a WebP even though the JVM cannot measure it`() =
        runTest {
            // The bug this test exists for: `sniff` allowed WebP while `readDimensions` could not
            // read one, so every WebP was refused as an unreadable header. A stock JDK ships no
            // WebP or AVIF reader, and adding one would put a decoder for untrusted bytes back
            // inside this process — the thing ADR-020 moved out. imgproxy measures it instead.
            server.enqueue(imageResponse(webpHeaderBytes(), contentType = "image/webp"))

            val result = fetcher().fetch(url())

            result.shouldBeInstanceOf<ImageFetchResult.Success>()
            result.contentType shouldBe "image/webp"
            result.width shouldBe null
            result.height shouldBe null
        }

    @Test
    fun `still refuses a PNG whose header will not parse`() =
        runTest {
            // The other half. A type the JVM *can* read, that it then cannot, is a corrupt file and
            // must still be refused — otherwise making dimensions optional would admit anything
            // wearing a PNG magic number.
            val corrupt = ByteArray(64).also { PNG_MAGIC_BYTES.copyInto(it) }
            server.enqueue(imageResponse(corrupt))

            val result = fetcher().fetch(url())

            result.shouldBeInstanceOf<ImageFetchResult.Rejected>()
            result.reason shouldContain "unreadable image header"
            result.kind shouldBe ImageFailureKind.NOT_AN_IMAGE
        }

    @Test
    fun `refuses on the declared Content-Length before reading the body`() =
        runTest {
            // The cheap defence: refuse on the header rather than after the download. MockWebServer
            // sets Content-Length from the body it is given, so the body itself has to exceed the
            // cap — which is exactly the honest case this branch is for.
            server.enqueue(imageResponse(pngBytes(width = 200, height = 200)))

            val result = fetcher(ImageProperties(fetchEnabled = true, maxBytes = 64)).fetch(url())

            result.shouldBeInstanceOf<ImageFetchResult.Rejected>()
            result.reason shouldContain "declared larger than"
            result.kind shouldBe ImageFailureKind.TOO_LARGE
        }

    @Test
    fun `reads an image larger than the scrapers' codec limit`() =
        runTest {
            // The bug this pins: the fetch read its body through the codec, whose 8 MB limit every
            // scraper shares, so raising `maxBytes` alone changed nothing (#6217, #7289).
            val tinyBuffer =
                WebClient
                    .builder()
                    .codecs { it.defaultCodecs().maxInMemorySize(1024) }
                    .build()
            val fetcher =
                ImageFetcher(
                    webClient = tinyBuffer,
                    ioDispatcher = Dispatchers.IO,
                    validator = permissiveValidator(),
                    properties = ImageProperties(fetchEnabled = true)
                )
            val png = noisePng(width = 64, height = 64)
            server.enqueue(imageResponse(png))

            val result = fetcher.fetch(url())

            result.shouldBeInstanceOf<ImageFetchResult.Success>()
            result.byteSize shouldBe png.size.toLong()
        }

    @Test
    fun `accepts a 12 MiB image under the default limit`() =
        runTest {
            // A print-size poster, the case #7289 raised the limit for. Padding after the PNG's end keeps the header readable.
            val padded = pngBytes(width = 200, height = 200) + ByteArray(12 * 1024 * 1024)
            server.enqueue(imageResponse(padded))

            val result = fetcher().fetch(url())

            result.shouldBeInstanceOf<ImageFetchResult.Success>()
            result.byteSize shouldBe padded.size.toLong()
        }

    @Test
    fun `cuts off a body over the limit that declares no length, as a size refusal`() =
        runTest {
            // Without the translation the row reads "fetch failed: DataBufferLimitException", and an
            // operator debugging a missing image goes looking at the network.
            server.enqueue(
                MockResponse
                    .Builder()
                    .code(200)
                    .setHeader("Content-Type", "image/png")
                    .chunkedBody(Buffer().write(pngBytes(width = 200, height = 200)), 64)
                    .build()
            )

            val result = fetcher(ImageProperties(fetchEnabled = true, maxBytes = 64)).fetch(url())

            result.shouldBeInstanceOf<ImageFetchResult.Rejected>()
            result.reason shouldContain "buffer limit"
            result.kind shouldBe ImageFailureKind.TOO_LARGE
        }

    @Test
    fun `sends an already-encoded URL verbatim rather than re-encoding it`() =
        runTest {
            // Frannz Club proxies every image through `images.copilot.events/resize?url=…` with the
            // whole target percent-encoded in the query. Passing that to `uri(String)` treats it as
            // a URI template and turns `%3A` into `%253A`, which the proxy answers 400. Twenty-two
            // images failed that way on staging before this was fixed. HtmlFetcher carries the same
            // guard, from the same class of bug on a venue's non-ASCII slugs.
            server.enqueue(imageResponse(pngBytes(width = 8, height = 8)))
            val encoded = "${url().substringBefore("/poster.png")}/resize?url=https%3A%2F%2Fexample.test%2Fa.jpg"

            fetcher().fetch(encoded).shouldBeInstanceOf<ImageFetchResult.Success>()

            val requested = server.takeRequest().target
            requested shouldContain "url=https%3A%2F%2Fexample.test%2Fa.jpg"
            // The failure this pins: a re-encoded '%' arrives as %25.
            requested shouldNotContain "%253A"
        }

    @Test
    fun `fetches a URL whose filename contains a literal space`() =
        runTest {
            // Wild at Heart names files `R1783504681V8 Wankers.jpeg`. A browser encodes the space
            // and fetches them; `URI` rejects the raw string, so 19 of them were recorded as
            // malformed URLs and never fetched. Encoding only the space cannot double-encode
            // anything, because a space is never legal in a URI to begin with.
            server.enqueue(imageResponse(pngBytes(width = 8, height = 8)))
            val spaced = "${url().substringBefore("/poster.png")}/img/R178 Wankers.jpeg"

            fetcher().fetch(spaced).shouldBeInstanceOf<ImageFetchResult.Success>()

            server.takeRequest().target shouldContain "R178%20Wankers.jpeg"
        }

    @Test
    fun `fetches a URL whose filename contains square brackets`() =
        runTest {
            server.enqueue(imageResponse(pngBytes(width = 8, height = 8)))
            val bracketed = "${url().substringBefore("/poster.png")}/img/Kunstlieder_[no_text_3_2].jpg"

            fetcher().fetch(bracketed).shouldBeInstanceOf<ImageFetchResult.Success>()

            server.takeRequest().target shouldContain "Kunstlieder_%5Bno_text_3_2%5D.jpg"
        }

    @Test
    fun `fetches a URL whose filename is Cyrillic, percent-encoded as UTF-8`() =
        runTest {
            server.enqueue(imageResponse(pngBytes(width = 8, height = 8)))
            val cyrillic = "${url().substringBefore("/poster.png")}/uploads/пост_берлин-1960x2450.png"

            fetcher().fetch(cyrillic).shouldBeInstanceOf<ImageFetchResult.Success>()

            server.takeRequest().target shouldBe "/uploads/%D0%BF%D0%BE%D1%81%D1%82_%D0%B1%D0%B5%D1%80%D0%BB%D0%B8%D0%BD-1960x2450.png"
        }

    @Test
    fun `refuses a body that is not an image at all`() =
        runTest {
            server.enqueue(imageResponse("<html><body>Not found</body></html>".toByteArray()))

            fetcher().fetch(url()).shouldBeInstanceOf<ImageFetchResult.Rejected>()
        }

    @Test
    fun `refuses a 200 with no body as an empty body`() =
        runTest {
            // Chunked and empty, so no Content-Length either: `awaitBody` threw NoSuchElementException here,
            // and the row read "fetch failed: NoSuchElementException" (#3708).
            server.enqueue(
                MockResponse
                    .Builder()
                    .code(200)
                    .setHeader("Content-Type", "image/jpeg")
                    .chunkedBody(Buffer(), 1)
                    .build()
            )

            val result = fetcher().fetch(url())

            result.shouldBeInstanceOf<ImageFetchResult.Rejected>()
            result.reason shouldBe "empty body"
            result.kind shouldBe ImageFailureKind.NOT_AN_IMAGE
        }

    @Test
    fun `refuses a 200 with Content-Length 0 as an empty body`() =
        runTest {
            // What Alte Kantine's image directory answers: `HTTP/2 200`, `content-length: 0`, `text/html`.
            server.enqueue(imageResponse(ByteArray(0), contentType = "text/html"))

            val result = fetcher().fetch(url())

            result.shouldBeInstanceOf<ImageFetchResult.Rejected>()
            result.reason shouldBe "empty body"
            result.kind shouldBe ImageFailureKind.NOT_AN_IMAGE
        }

    /** A minimal RIFF/WEBP header: enough for the sniffer, not a decodable image. */
    private fun webpHeaderBytes(): ByteArray =
        "RIFF".toByteArray(Charsets.US_ASCII) +
            byteArrayOf(0, 0, 0, 0) +
            "WEBPVP8 ".toByteArray(Charsets.US_ASCII) +
            ByteArray(32)

    private fun url() = server.url("/poster.png").toString()

    private suspend fun kindOfFault(fault: Exception): ImageFailureKind {
        val failing = WebClient.builder().filter { _, _ -> Mono.error(fault) }.build()
        return fetcherOver(failing, permissiveValidator()).fetch(url()).shouldBeInstanceOf<ImageFetchResult.Rejected>().kind
    }

    private fun fetcherOver(
        webClient: WebClient,
        validator: ImageUrlValidator
    ) = ImageFetcher(webClient, Dispatchers.IO, validator, ImageProperties(fetchEnabled = true))

    private fun imageResponse(
        body: ByteArray,
        contentType: String = "image/png",
        etag: String? = null
    ) = MockResponse
        .Builder()
        .code(200)
        .setHeader("Content-Type", contentType)
        .apply { etag?.let { setHeader("ETag", it) } }
        .body(Buffer().write(body))
        .build()

    private fun pngBytes(
        width: Int,
        height: Int
    ): ByteArray =
        ByteArrayOutputStream()
            .also { ImageIO.write(BufferedImage(width, height, BufferedImage.TYPE_INT_RGB), "png", it) }
            .toByteArray()

    /** A PNG that does not compress, so its size grows with its pixels. */
    private fun noisePng(
        width: Int,
        height: Int
    ): ByteArray {
        val random = java.util.Random(7289)
        val image = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
        for (x in 0 until width) for (y in 0 until height) image.setRGB(x, y, random.nextInt())
        return ByteArrayOutputStream().also { ImageIO.write(image, "png", it) }.toByteArray()
    }

    private fun sha256Hex(bytes: ByteArray): String =
        java.security.MessageDigest
            .getInstance("SHA-256")
            .digest(bytes)
            .joinToString("") { "%02x".format(Locale.ROOT, it) }
}

private val PNG_MAGIC_BYTES = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)

/** The importer's [de.norm.events.scraper.SCRAPER_WEB_CLIENT], with the real guard except for [permittedPort]. */
private fun redirectFollowingWebClient(permittedPort: Int): WebClient {
    val properties = ScraperProperties(politeDelayMillis = 0)
    val config = ScraperHttpClientConfig()
    val connections = config.scraperConnectionProvider(properties)
    val throttle = config.perHostThrottlingFilter(properties)
    val base = config.scraperBaseWebClient(WebClient.builder(), properties, connections, throttle, { null }, Dispatchers.IO)
    return config.scraperWebClient(
        WebClient.builder(),
        properties,
        connections,
        throttle,
        RobotsRulesCache(base, properties),
        object : ImageUrlValidator() {
            override fun reject(url: String): String? = if (URI(url).port == permittedPort) null else super.reject(url)
        },
        Dispatchers.IO
    )
}

private fun testWebClient(plainUserAgentHosts: Set<String>): WebClient {
    val properties = ScraperProperties(politeDelayMillis = 0, plainUserAgentHosts = plainUserAgentHosts)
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
