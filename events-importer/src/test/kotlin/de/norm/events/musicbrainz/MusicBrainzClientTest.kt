package de.norm.events.musicbrainz

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldStartWith
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.SocketEffect
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.support.DefaultListableBeanFactory
import org.springframework.boot.info.BuildProperties
import org.springframework.web.reactive.function.client.WebClient
import java.time.Duration
import java.util.concurrent.TimeUnit

/**
 * The real [WebClient] pipeline against a local server: the request shape MusicBrainz insists on,
 * and what a 503, a timeout or a dropped connection turns into.
 */
class MusicBrainzClientTest {
    private lateinit var server: MockWebServer

    @BeforeEach
    fun startServer() {
        server = MockWebServer()
        server.start()
    }

    @AfterEach
    fun stopServer() {
        server.close()
    }

    private fun client(): MusicBrainzClient {
        // No pause between requests, no backoff and a short timeout, so the tests assert decisions rather than wait.
        val properties =
            MusicBrainzProperties(
                baseUrl = server.url("/ws/2/").toString(),
                politeDelayMillis = 0,
                timeout = Duration.ofMillis(TIMEOUT_MILLIS),
                backoff = Duration.ZERO
            )
        val webClient =
            MusicBrainzHttpClientConfig().musicBrainzWebClient(
                webClientBuilder = WebClient.builder(),
                properties = properties,
                buildProperties = DefaultListableBeanFactory().getBeanProvider(BuildProperties::class.java)
            )
        return MusicBrainzClient(webClient, properties)
    }

    private fun slow() =
        MockResponse
            .Builder()
            .code(200)
            .body("{}")
            .headersDelay(TIMEOUT_MILLIS * 5, TimeUnit.MILLISECONDS)
            .build()

    private fun json(body: String) =
        MockResponse
            .Builder()
            .code(200)
            .addHeader("Content-Type", "application/json")
            .body(body)
            .build()

    @Test
    fun `asks the artist search with the trailing slash, a quoted phrase, JSON and ten candidates`() =
        runTest {
            // Score and tags come along and are ignored; tags are the CC BY-NC-SA half. Type, disambiguation,
            // area and life span are read for the admin's review (#2946).
            server.enqueue(
                json(
                    """
                    {"created": "now", "count": 1, "offset": 0, "artists": [
                      {"id": "abc", "name": "Accept", "sort-name": "Accept", "country": "DE", "score": 100, "type": "Group",
                       "disambiguation": "German heavy metal band", "area": {"id": "x", "type": "Country", "name": "Germany"},
                       "life-span": {"begin": "1976", "ended": null},
                       "tags": [{"name": "metal"}], "aliases": [{"name": "Akzept", "type": "Artist name"}]}
                    ]}
                    """.trimIndent()
                )
            )

            val candidates = client().search("Accept")

            candidates shouldBe
                listOf(
                    MusicBrainzCandidate(
                        id = "abc",
                        name = "Accept",
                        sortName = "Accept",
                        country = "DE",
                        aliases = listOf(MusicBrainzAlias("Akzept")),
                        type = "Group",
                        disambiguation = "German heavy metal band",
                        area = MusicBrainzArea("Germany"),
                        lifeSpan = MusicBrainzLifeSpan(begin = "1976")
                    )
                )
            val recorded = server.takeRequest()
            recorded.target shouldBe "/ws/2/artist/?query=artist%3A%22Accept%22&fmt=json&limit=10"
            recorded.headers["User-Agent"]!! shouldStartWith "event-junkie/dev ( https://github.com/enorm-labs/event-junkie )"
            recorded.headers["Accept"] shouldBe "application/json"
        }

    @Test
    fun `escapes the quote and the backslash that would end the phrase early`() =
        runTest {
            server.enqueue(json("""{"artists":[]}"""))

            client().search("""Say "Hi" \ Bye""") shouldHaveSize 0

            server.takeRequest().target shouldContain "query=artist%3A%22Say%20%5C%22Hi%5C%22%20%5C%5C%20Bye%22"
        }

    @Test
    fun `a 503 is retried three times, and a fourth one is unavailable`() =
        runTest {
            repeat(3) { server.enqueue(MockResponse.Builder().code(503).build()) }
            server.enqueue(json("""{"artists":[{"id":"x","name":"Pici Mazzei"}]}"""))

            client().search("Pici") shouldHaveSize 1
            server.requestCount shouldBe 4

            repeat(4) { server.enqueue(MockResponse.Builder().code(503).build()) }
            shouldThrow<MusicBrainzUnavailableException> { client().search("Pici") }.message shouldContain "4 times"
            server.requestCount shouldBe 8
        }

    @Test
    fun `a 503 names the rate limit that refused it`() =
        runTest {
            repeat(4) {
                server.enqueue(
                    MockResponse
                        .Builder()
                        .code(503)
                        .addHeader("X-RateLimit-Who", "search-shed")
                        .build()
                )
            }

            shouldThrow<MusicBrainzUnavailableException> { client().search("Pici") }.message shouldContain
                "answered 503 (X-RateLimit-Who: search-shed) 4 times"
        }

    @Test
    fun `a timeout is retried like a 503, and a fourth one is unavailable with the timeout as its cause`() =
        runTest {
            server.enqueue(slow())
            server.enqueue(json("""{"artists":[{"id":"x","name":"Pici Mazzei"}]}"""))

            client().search("Pici") shouldHaveSize 1
            server.requestCount shouldBe 2

            repeat(4) { server.enqueue(slow()) }
            val error = shouldThrow<MusicBrainzUnavailableException> { client().search("Pici") }
            error.message shouldContain "timed out 4 times"
            generateSequence<Throwable>(error) { it.cause }.any { it is io.netty.handler.timeout.ReadTimeoutException }.shouldBeTrue()
            server.requestCount shouldBe 6
        }

    @Test
    fun `a connection closed before the answer is retried like a 503`() =
        runTest {
            server.enqueue(MockResponse.Builder().onResponseStart(SocketEffect.CloseSocket()).build())
            server.enqueue(json("""{"id":"x","name":"Pici","relations":[]}"""))

            client().artist("x")?.name shouldBe "Pici"
            server.requestCount shouldBe 2
        }

    @Test
    fun `any other error status is unavailable too, and never a parsed body`() =
        runTest {
            server.enqueue(
                MockResponse
                    .Builder()
                    .code(400)
                    .body("""{"error":"bad query"}""")
                    .build()
            )

            shouldThrow<MusicBrainzUnavailableException> { client().search("x") }.message shouldContain "400"
        }

    @Test
    fun `a closed server is unavailable rather than a stack trace`() =
        runTest {
            val client = client()
            server.close()

            shouldThrow<MusicBrainzUnavailableException> { client.search("x") }
        }

    @Test
    fun `reads one entity with its URL relationships, and a 404 is no entity rather than an error`() =
        runTest {
            server.enqueue(
                json(
                    javaClass.classLoader
                        .getResourceAsStream("musicbrainz/artist-klock.json")!!
                        .bufferedReader()
                        .readText()
                )
            )
            server.enqueue(
                MockResponse
                    .Builder()
                    .code(404)
                    .body("""{"error":"Not Found"}""")
                    .build()
            )

            val klock = client().artist("mbid-klock")
            server.takeRequest().target shouldBe "/ws/2/artist/mbid-klock?inc=url-rels&fmt=json"
            klock?.name shouldBe "Ben Klock"
            klock?.type shouldBe "Person"
            klock?.relations?.count { it.type == "soundcloud" } shouldBe 1

            client().artist("mbid-klock").shouldBeNull()
        }

    @Test
    fun `asks which artists link a URL, keeps the current artist relationships, and a 404 is none`() =
        runTest {
            server.enqueue(
                json(
                    """
                    {"id":"u1","resource":"https://www.discogs.com/artist/4480","relations":[
                      {"type":"discogs","target-type":"artist","ended":false,"artist":{"id":"mbid-a","name":"Massive Attack"}},
                      {"type":"discogs","target-type":"artist","ended":true,"artist":{"id":"mbid-old","name":"Old"}},
                      {"type":"discogs","target-type":"label","ended":false,"label":{"id":"mbid-label","name":"A Label"}},
                      {"type":"discogs","target-type":"artist","ended":false,"artist":{"id":"mbid-a","name":"Massive Attack"}}
                    ]}
                    """.trimIndent()
                )
            )
            server.enqueue(
                MockResponse
                    .Builder()
                    .code(404)
                    .body("""{"error":"Not Found"}""")
                    .build()
            )

            client().artistsLinkedTo("https://www.discogs.com/artist/4480") shouldBe listOf("mbid-a")
            server.takeRequest().target shouldBe
                "/ws/2/url?resource=https%3A%2F%2Fwww.discogs.com%2Fartist%2F4480&inc=artist-rels&fmt=json"
            client().artistsLinkedTo("https://www.discogs.com/artist/1") shouldBe emptyList()
        }

    @Test
    fun `reads one artist with its aliases as a candidate`() =
        runTest {
            server.enqueue(json("""{"id":"mbid-aki","name":"高瀬アキ","sort-name":"Takase, Aki","aliases":[{"name":"Aki Takase"}]}"""))

            val aki = client().candidate("mbid-aki")
            server.takeRequest().target shouldBe "/ws/2/artist/mbid-aki?inc=aliases&fmt=json"
            aki?.aliases?.map { it.name } shouldBe listOf("Aki Takase")
            aki?.sortName shouldBe "Takase, Aki"
        }

    @Test
    fun `an entity read is retried behind a 503 like a search`() =
        runTest {
            server.enqueue(MockResponse.Builder().code(503).build())
            server.enqueue(json("""{"id":"x","name":"Pici","relations":[]}"""))

            client().artist("x")?.name shouldBe "Pici"
            server.requestCount shouldBe 2
        }

    @Test
    fun `a merged MBID is followed to its survivor`() =
        runTest {
            server.enqueue(
                MockResponse
                    .Builder()
                    .code(301)
                    .addHeader("Location", server.url("/ws/2/artist/survivor?inc=url-rels&fmt=json").toString())
                    .build()
            )
            server.enqueue(json("""{"id":"survivor","name":"Pici","relations":[]}"""))

            client().artist("merged")?.id shouldBe "survivor"
            server.requestCount shouldBe 2
        }

    private companion object {
        const val TIMEOUT_MILLIS = 200L
    }
}
