package de.norm.events.artist

import de.norm.events.POSTGRES_TEST_IMAGE
import de.norm.events.connect
import de.norm.events.execute
import de.norm.events.flyway
import de.norm.events.rows
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.collections.shouldContainExactly
import org.junit.jupiter.api.Test
import org.testcontainers.postgresql.PostgreSQLContainer
import java.sql.Connection

/** Runs V417 against the nights of both acts called DJ Storm, and against a database without the Metalheadz ones (#7977). */
class SplitDjStormMigrationTest {
    @Test
    fun `the Gretchen and Berghain nights move to dj-storm-2 in place and the rest stay`() {
        afterMigrating(PARTY_NIGHTS + METALHEADZ_NIGHTS) { connection ->
            assertSoftly {
                billings(connection) shouldContainExactly
                    (METALHEADZ_NIGHTS.map { "$it dj-storm-2 $PLACE" } + PARTY_NIGHTS.map { "$it dj-storm $PLACE" }).sorted()
                artists(connection) shouldContainExactly listOf("dj-storm DJ Storm", "dj-storm-2 DJ Storm")
            }
        }
    }

    @Test
    fun `it changes nothing where neither source bills the act`() {
        afterMigrating(PARTY_NIGHTS) { connection ->
            assertSoftly {
                billings(connection) shouldContainExactly PARTY_NIGHTS.map { "$it dj-storm $PLACE" }.sorted()
                artists(connection) shouldContainExactly listOf("dj-storm DJ Storm")
            }
        }
    }

    private fun billings(connection: Connection): List<String> =
        rows(
            connection,
            "SELECT concat_ws(' ', e.source_id, a.slug, ea.billing_order) FROM events.event_artist ea " +
                "JOIN events.event e ON e.id = ea.event_id JOIN events.artist a ON a.id = ea.artist_id"
        ) { it.getString(1) }.sorted()

    private fun artists(connection: Connection): List<String> =
        rows(connection, "SELECT concat(slug, ' ', name) FROM events.artist ORDER BY slug") { it.getString(1) }

    private fun afterMigrating(
        billingEvents: List<String>,
        check: (Connection) -> Unit
    ) {
        PostgreSQLContainer(POSTGRES_TEST_IMAGE).use { postgres ->
            postgres.start()
            flyway(postgres, "416").migrate()
            connect(postgres).use { connection ->
                execute(connection, "INSERT INTO events.venue (name, slug) VALUES ('Venue', 'venue')")
                execute(connection, "INSERT INTO events.artist (name, slug) VALUES ('DJ Storm', 'dj-storm')")
                billingEvents.forEachIndexed { index, sourceId ->
                    execute(
                        connection,
                        "INSERT INTO events.event (venue_id, title, slug, event_date, source_id) " +
                            "SELECT id, 'Night', 'night-$index', DATE '2027-01-16', '$sourceId' FROM events.venue"
                    )
                }
                execute(
                    connection,
                    "INSERT INTO events.event_artist (event_id, artist_id, billing_order) " +
                        "SELECT e.id, a.id, $PLACE FROM events.event e, events.artist a"
                )
                flyway(postgres, "417").migrate()
                check(connection)
            }
        }
    }

    private companion object {
        const val PLACE = 3
        val PARTY_NIGHTS = listOf("matrix:1", "maxxim:12508", "kantine_am_berghain:1")
        val METALHEADZ_NIGHTS = listOf("berghain:80802", "gretchen:3624")
    }
}
