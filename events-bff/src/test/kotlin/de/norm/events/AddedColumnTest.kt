package de.norm.events

import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.http.HttpStatus
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.web.reactive.server.EntityExchangeResult
import org.springframework.test.web.reactive.server.WebTestClient
import org.testcontainers.postgresql.PostgreSQLContainer
import java.io.File
import java.time.Duration
import java.time.Instant

/**
 * The outgoing BFF while the new release's migration adds a column to a table it reads (#3648).
 * `findById` selects `venue.*`, so a statement the driver prepared before the `ALTER TABLE` changes
 * its result type and its transaction aborts. Production logged five 500s that way beside V178 and
 * V179, each a `25P02` on that `SELECT`.
 *
 * Its own container, because the test alters the schema, and the response cache is off so that
 * every request reaches the database.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = ["app.api.cache.ttl-seconds=0"])
class AddedColumnTest {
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
    fun `answers on every pooled connection after a migration adds a column to a table it reads`() {
        psql(
            "WITH v AS (INSERT INTO events.venue (name, slug) VALUES ('Probe', '$SLUG') RETURNING id) " +
                "INSERT INTO events.event (venue_id, title, slug, event_date, source_id) SELECT id, 'Probe', '$SLUG', CURRENT_DATE + 7, 'probe:1' FROM v"
        )
        repeat(WARM_UP_ROUNDS) { (1..POOL_SIZE).toList().parallelStream().forEach { _ -> getEventOk() } }

        psql("ALTER TABLE events.venue ADD COLUMN added_by_test TEXT")

        repeat(POOL_SIZE + 2) { getEventOk() }
    }

    @Test
    fun `the test configuration disables the statement cache exactly as the shipped one`() {
        listOf("src/main/resources/application.yaml", "src/test/resources/application.yaml").forEach { path ->
            withClue("$path must set it, because the test file shadows the main one") {
                File(path).readLines().map { it.trim() } shouldContain "preparedStatementCacheQueries: 0"
            }
        }
    }

    private fun getEventOk() {
        val result = getEvent()
        if (result.status != HttpStatus.OK) throw AssertionError(failureReport(result))
    }

    /**
     * Who answered, and whether the row was there: a 404 without the BFF's problem detail came from another server, and one with
     * it beside a stored row is a false 404 (#7856). The second request is for the report only and never passes the test.
     */
    private fun failureReport(result: EntityExchangeResult<String>): String {
        val row = psql("SELECT id, slug, created_at, now() FROM events.event WHERE slug = '$SLUG'")
        val again = runCatching { getEvent().toString() }.getOrElse { it.toString() }
        return "Expected 200 from port $port at ${Instant.now()}, got ${result.status}\n$result\n" +
            "Row in PostgreSQL on port ${postgres.firstMappedPort}: ${row.ifBlank { "none" }}\nThe same request again:\n$again"
    }

    private fun getEvent(): EntityExchangeResult<String> =
        client
            .get()
            .uri("/events/$SLUG")
            .exchange()
            .expectBody(String::class.java)
            .returnResult()

    private fun psql(sql: String): String {
        val result = postgres.execInContainer("psql", "-U", postgres.username, "-d", postgres.databaseName, "-v", "ON_ERROR_STOP=1", "-Atc", sql)
        withClue(result.stderr) { result.exitCode shouldBe 0 }
        return result.stdout.trim()
    }

    companion object {
        private const val POOL_SIZE = 10
        private const val WARM_UP_ROUNDS = 3
        private const val SLUG = "probe"

        private val postgres: PostgreSQLContainer = PostgreSQLContainer(POSTGRES_TEST_IMAGE)

        @JvmStatic
        @DynamicPropertySource
        fun properties(registry: DynamicPropertyRegistry) {
            postgres.start()
            registry.add("spring.r2dbc.url") { "r2dbc:postgresql://${postgres.host}:${postgres.firstMappedPort}/${postgres.databaseName}" }
            registry.add("spring.r2dbc.username", postgres::getUsername)
            registry.add("spring.r2dbc.password", postgres::getPassword)
            registry.add("spring.flyway.url", postgres::getJdbcUrl)
            registry.add("spring.flyway.user", postgres::getUsername)
            registry.add("spring.flyway.password", postgres::getPassword)
        }
    }
}
