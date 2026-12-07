package de.norm.events.importing

import de.norm.events.BaseControllerTest
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.r2dbc.core.await
import org.springframework.r2dbc.core.awaitSingle
import java.time.OffsetDateTime
import java.util.Optional

/** The V327 trigger writes `enabled_at` only when `enabled` goes from false to true (#5806). Raw SQL, as a migration or psql enables a source. */
class EventSourceEnabledAtIntegrationTest : BaseControllerTest() {
    @BeforeEach
    fun seed(): Unit =
        runBlocking {
            val venueId =
                databaseClient
                    .sql(
                        "INSERT INTO events.venue (name, slug, address, city, postal_code) " +
                            "VALUES ('Test Venue', 'test-venue', 'Somewhere 1', 'Berlin', '10999') RETURNING id"
                    ).map { row, _ -> row.get("id", Number::class.java)!!.toLong() }
                    .awaitSingle()
            listOf("on" to true, "off" to false).forEach { (slug, enabled) ->
                databaseClient
                    .sql(
                        "INSERT INTO events.event_source (venue_id, name, slug, url, source_type, enabled) " +
                            "VALUES ($venueId, '$slug', '$slug', 'https://$slug.example/events', 'CASSIOPEIA', $enabled)"
                    ).await()
            }
        }

    @Test
    fun `enabling a disabled source stamps enabled_at`(): Unit =
        runBlocking {
            setEnabled("off", true)

            enabledAt("off").shouldNotBeNull()
        }

    @Test
    fun `an update that leaves enabled true does not stamp it`(): Unit =
        runBlocking {
            setEnabled("on", true)

            enabledAt("on").shouldBeNull()
        }

    @Test
    fun `disabling keeps the previous stamp`(): Unit =
        runBlocking {
            setEnabled("off", true)
            val stamped = enabledAt("off")

            setEnabled("off", false)

            enabledAt("off") shouldBe stamped
        }

    private suspend fun setEnabled(
        slug: String,
        enabled: Boolean
    ) = databaseClient.sql("UPDATE events.event_source SET enabled = $enabled WHERE slug = '$slug'").await()

    private suspend fun enabledAt(slug: String): OffsetDateTime? =
        databaseClient
            .sql("SELECT enabled_at FROM events.event_source WHERE slug = '$slug'")
            .map { row, _ -> Optional.ofNullable(row.get("enabled_at", OffsetDateTime::class.java)) }
            .awaitSingle()
            .orElse(null)
}
