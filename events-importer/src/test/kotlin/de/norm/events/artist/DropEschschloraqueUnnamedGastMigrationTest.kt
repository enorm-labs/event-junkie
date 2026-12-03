package de.norm.events.artist

import de.norm.events.POSTGRES_TEST_IMAGE
import de.norm.events.connect
import de.norm.events.flyway
import de.norm.events.rows
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.testcontainers.postgresql.PostgreSQLContainer
import java.sql.Connection

/**
 * Runs V309 against the Eschschloraque night that billed `Jonas Poppe & Gast` (event 16288) and the Kantine am Berghain
 * night that bills the band Gast (event 6691): only the Eschschloraque link to `gast` goes.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class DropEschschloraqueUnnamedGastMigrationTest {
    private val postgres = PostgreSQLContainer(POSTGRES_TEST_IMAGE)
    private lateinit var connection: Connection

    @BeforeAll
    fun migrateAndPlant() {
        postgres.start()
        flyway(postgres, "307").migrate()
        connection = connect(postgres)
        connection.createStatement().use { statement ->
            statement.execute("SET search_path TO events")
            statement.execute("INSERT INTO venue (name, slug) VALUES ('Fixture', 'fixture')")
            statement.execute("INSERT INTO artist (name, slug) VALUES ('Gast', 'gast'), ('Jonas Poppe', 'jonas-poppe')")
            LINKS.forEach { (sourceId, slugs) ->
                statement.execute(
                    "INSERT INTO event (venue_id, title, slug, event_date, source_id) " +
                        "SELECT id, '$sourceId', '${sourceId.replace(':', '-')}', DATE '2026-12-02', '$sourceId' FROM venue"
                )
                slugs.forEachIndexed { order, slug ->
                    statement.execute(
                        "INSERT INTO event_artist (event_id, artist_id, billing_order) SELECT e.id, a.id, $order FROM event e, artist a " +
                            "WHERE e.source_id = '$sourceId' AND a.slug = '$slug'"
                    )
                }
            }
        }
        flyway(postgres, "309").migrate()
    }

    @AfterAll
    fun stop() {
        connection.close()
        postgres.stop()
    }

    @Test
    fun `only the Eschschloraque night loses its gast link`() {
        rows(
            connection,
            "SELECT e.source_id || '|' || a.slug FROM events.event_artist ea " +
                "JOIN events.event e ON e.id = ea.event_id JOIN events.artist a ON a.id = ea.artist_id"
        ) { it.getString(1) } shouldContainExactlyInAnyOrder
            listOf(
                "eschschloraque:die-vertretung-02122026|jonas-poppe",
                "kantine-am-berghain:gast-02112026|gast"
            )
    }

    @Test
    fun `the artist gast stays`() {
        rows(connection, "SELECT slug FROM events.artist ORDER BY slug") { it.getString(1) } shouldContainExactly listOf("gast", "jonas-poppe")
    }

    private companion object {
        val LINKS =
            mapOf(
                "eschschloraque:die-vertretung-02122026" to listOf("jonas-poppe", "gast"),
                "kantine-am-berghain:gast-02112026" to listOf("gast")
            )
    }
}
