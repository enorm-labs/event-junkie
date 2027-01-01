package de.norm.events

import io.kotest.assertions.withClue
import io.kotest.matchers.comparables.shouldBeGreaterThanOrEqualTo
import io.kotest.matchers.shouldBe
import io.r2dbc.spi.Connection
import io.r2dbc.spi.ConnectionFactory
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment
import org.springframework.boot.test.system.CapturedOutput
import org.springframework.boot.test.system.OutputCaptureExtension
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.context.annotation.Import
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.test.web.reactive.server.WebTestClient
import reactor.core.publisher.Mono
import java.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.measureTime

/**
 * A request that needs the database while every pooled connection is checked out for good (#7777).
 *
 * Its own context: one pooled connection for the test to hold, a short acquire limit, and no response cache.
 */
@SpringBootTest(
    webEnvironment = WebEnvironment.RANDOM_PORT,
    properties = ["spring.r2dbc.pool.max-size=1", "spring.r2dbc.pool.initial-size=1", "spring.r2dbc.pool.max-acquire-time=300ms", "app.api.cache.ttl-seconds=0"]
)
@Import(PostgresTestcontainersConfiguration::class)
@ExtendWith(OutputCaptureExtension::class)
class PoolExhaustionTest {
    @Autowired private lateinit var connectionFactory: ConnectionFactory

    @Suppress("VarCouldBeVal") // Spring writes this field after construction, which a val does not allow.
    @LocalServerPort
    private var port: Int = 0

    private val client: WebTestClient by lazy {
        WebTestClient
            .bindToServer()
            .baseUrl("http://localhost:$port/api")
            .responseTimeout(Duration.ofSeconds(30))
            .build()
    }

    @Test
    fun `an emptied pool answers 500 with one log line, and serves again once a connection is back`(output: CapturedOutput) {
        getVenues().expectStatus().isOk
        val held = checkNotNull(Mono.from<Connection>(connectionFactory.create()).block())
        try {
            val elapsed =
                measureTime {
                    getVenues()
                        .expectStatus()
                        .isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR)
                        .expectHeader()
                        .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                }
            withClue("the limit applies to each attempt, so the retries multiply it") { elapsed shouldBeGreaterThanOrEqualTo MAX_ACQUIRE_TIME * ATTEMPTS }
        } finally {
            Mono.from(held.close()).block()
        }

        withClue("one error line for the request, not one per attempt") {
            output.out.lines().count { "500 Server Error for HTTP GET \"/api/venues\"" in it } shouldBe 1
            output.out.lines().count { " ERROR " in it } shouldBe 1
        }
        getVenues().expectStatus().isOk
    }

    private fun getVenues() = client.get().uri("/venues").exchange()

    private companion object {
        val MAX_ACQUIRE_TIME = 300.milliseconds

        /** The first attempt and `acquire-retry: 10`. */
        const val ATTEMPTS = 11
    }
}
