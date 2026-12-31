package de.norm.events.image

import de.norm.events.POSTGRES_TEST_IMAGE
import de.norm.events.connect
import de.norm.events.flyway
import de.norm.events.rows
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.testcontainers.postgresql.PostgreSQLContainer

/** Runs V409 over a row for each text the fetcher has stored. */
class CachedImageFailureKindMigrationTest {
    private val kindByReason =
        mapOf(
            "HTTP 404" to "HTTP_ERROR",
            "HTTP 429" to "THROTTLED",
            "declared larger than 16777216 bytes" to "TOO_LARGE",
            "larger than 16777216 bytes" to "TOO_LARGE",
            "larger than the 16777216 byte buffer limit" to "TOO_LARGE",
            "larger than 50000000 pixels" to "TOO_LARGE",
            "not an allowed image type" to "NOT_AN_IMAGE",
            "unreadable image header" to "NOT_AN_IMAGE",
            "empty body" to "NOT_AN_IMAGE",
            "fetch failed: RobotsDisallowedException" to "ROBOTS",
            "fetch failed: WebClientRequestException" to "FETCH_FAILED",
            "host does not resolve" to "FETCH_FAILED",
            "redirect refused: host does not resolve" to "FETCH_FAILED",
            "redirect refused: resolves to a blocked address" to "URL_REFUSED",
            "malformed URL" to "URL_REFUSED",
            "scheme is not http or https" to "URL_REFUSED",
            "no host" to "URL_REFUSED",
            "resolves to a blocked address" to "URL_REFUSED"
        )

    @Test
    fun `gives each failed row its kind, and a blank derivative none`() {
        PostgreSQLContainer(POSTGRES_TEST_IMAGE).use { postgres ->
            postgres.start()
            flyway(postgres, "408").migrate()
            connect(postgres).use { connection ->
                connection.createStatement().use { statement ->
                    kindByReason.keys.forEach {
                        statement.execute("INSERT INTO events.cached_image (source_url, failed_at, failure_reason) VALUES ('$it', now(), '$it')")
                    }
                    statement.execute(
                        "INSERT INTO events.cached_image (source_url, failure_reason) VALUES ('blank', 'blank derivative: luminance spread 0.00')"
                    )
                }
                flyway(postgres, "409").migrate()

                rows(connection, "SELECT source_url, failure_kind FROM events.cached_image") { it.getString(1) to it.getString(2) }
                    .toMap() shouldBe kindByReason + ("blank" to null)
            }
        }
    }
}
