package de.norm.events.artist

import de.norm.events.POSTGRES_TEST_IMAGE
import de.norm.events.connect
import de.norm.events.execute
import de.norm.events.flyway
import de.norm.events.rows
import de.norm.events.slug.SlugGenerator
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.testcontainers.postgresql.PostgreSQLContainer
import java.sql.Connection

/** Runs V412 against two sources' nights that bill the slug `dj` last, once as the placeholder and once as a real act (#7841). */
class DropUnnamedDjMigrationTest {
    @Test
    fun `the placeholder goes from both nights, and each night keeps its named act`() {
        afterMigrating("DJ ______") { connection ->
            assertSoftly {
                artists(connection) shouldContainExactly listOf("wilco")
                billings(connection) shouldContainExactly NIGHTS.map { "$it wilco 0" }
            }
        }
    }

    @Test
    fun `a real act on the slug keeps its row and its links`() {
        afterMigrating("DJ") { connection ->
            assertSoftly {
                artists(connection) shouldContainExactly listOf(SLUG, "wilco")
                billings(connection) shouldContainExactly NIGHTS.flatMap { listOf("$it wilco 0", "$it $SLUG 1") }
            }
        }
    }

    @Test
    fun `the slug in the file is the one the name takes`() {
        SlugGenerator.slugify("DJ ______") shouldBe SLUG
    }

    private fun artists(connection: Connection): List<String> = rows(connection, "SELECT slug FROM events.artist ORDER BY slug") { it.getString(1) }

    private fun billings(connection: Connection): List<String> =
        rows(
            connection,
            "SELECT e.source_id || ' ' || a.slug || ' ' || ea.billing_order FROM events.event_artist ea " +
                "JOIN events.event e ON e.id = ea.event_id JOIN events.artist a ON a.id = ea.artist_id ORDER BY e.source_id, ea.billing_order"
        ) { it.getString(1) }

    private fun afterMigrating(
        name: String,
        check: (Connection) -> Unit
    ) {
        PostgreSQLContainer(POSTGRES_TEST_IMAGE).use { postgres ->
            postgres.start()
            flyway(postgres, "411").migrate()
            connect(postgres).use { connection ->
                execute(connection, "INSERT INTO events.venue (name, slug) VALUES ('Venue', 'venue')")
                execute(connection, "INSERT INTO events.artist (name, slug) VALUES ('Wilco', 'wilco'), ('$name', '$SLUG')")
                NIGHTS.forEachIndexed { index, sourceId ->
                    execute(
                        connection,
                        "INSERT INTO events.event (venue_id, title, slug, event_date, source_id) " +
                            "SELECT id, 'Night', 'night-$index', DATE '2027-02-12', '$sourceId' FROM events.venue"
                    )
                }
                execute(
                    connection,
                    "INSERT INTO events.event_artist (event_id, artist_id, billing_order) " +
                        "SELECT e.id, a.id, CASE a.slug WHEN '$SLUG' THEN 1 ELSE 0 END FROM events.event e, events.artist a"
                )
                flyway(postgres, "412").migrate()
                check(connection)
            }
        }
    }

    private companion object {
        const val SLUG = "dj"
        val NIGHTS = listOf("crack_bellmer:turnland-takeover", "frannz_club:friday-i-m-in-love")
    }
}
