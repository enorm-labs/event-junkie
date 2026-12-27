package de.norm.events.popularity

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldStartWith
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.support.DefaultListableBeanFactory
import org.springframework.boot.info.BuildProperties
import org.springframework.web.reactive.function.client.WebClient

/** The ListenBrainz read against a local server, on responses in the shape the API answers. */
class ListenBrainzClientTest {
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

    private fun properties() =
        PopularityProperties(
            listenBrainzBaseUrl = server.url("/1/").toString(),
            listenBrainzDelayMillis = 0
        )

    private val buildProperties = DefaultListableBeanFactory().getBeanProvider(BuildProperties::class.java)

    private fun listenBrainz() =
        properties().let { ListenBrainzClient(PopularityHttpClientConfig().listenBrainzWebClient(WebClient.builder(), it, buildProperties), it) }

    private fun json(
        body: String,
        code: Int = 200
    ) = MockResponse
        .Builder()
        .code(code)
        .addHeader("Content-Type", "application/json")
        .body(body)
        .build()

    @Test
    fun `posts the ids to ListenBrainz and reads each total_user_count, zero included, unknown ids left out`() =
        runTest {
            server.enqueue(
                json(
                    """
                    [{"artist_mbid":"a1","total_listen_count":900,"total_user_count":60},
                     {"artist_mbid":"a2","total_listen_count":0,"total_user_count":0},
                     {"artist_mbid":"a3","total_listen_count":null,"total_user_count":null}]
                    """.trimIndent()
                )
            )

            listenBrainz().listeners(listOf("a1", "a2", "a3")) shouldBe mapOf("a1" to 60, "a2" to 0)

            val request = server.takeRequest()
            request.method shouldBe "POST"
            request.target shouldBe "/1/popularity/artist"
            request.body!!.utf8() shouldBe """{"artist_mbids":["a1","a2","a3"]}"""
            request.headers["User-Agent"]!! shouldStartWith "event-junkie/dev"
        }

    @Test
    fun `refuses more than one ListenBrainz batch, and sends nothing for none`() =
        runTest {
            shouldThrow<IllegalArgumentException> { listenBrainz().listeners(List(101) { "id$it" }) }
            listenBrainz().listeners(emptyList()) shouldBe emptyMap()
            server.requestCount shouldBe 0
        }

    @Test
    fun `an error status from ListenBrainz is unavailable`() =
        runTest {
            server.enqueue(json("""{"code":429,"error":"rate limited"}""", code = 429))

            shouldThrow<PopularityUnavailableException> { listenBrainz().listeners(listOf("a1")) }
        }
}
