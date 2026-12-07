package de.norm.events.event

import de.norm.events.POSTGRES_TEST_IMAGE
import de.norm.events.connect
import de.norm.events.flyway
import de.norm.events.rows
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.testcontainers.postgresql.PostgreSQLContainer
import java.sql.Connection

/** Runs V331 against date changes at Soulcat and at another source, and a Soulcat change of another field. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class DropSoulcatRecycledPostDateChangesMigrationTest {
    private val postgres = PostgreSQLContainer(POSTGRES_TEST_IMAGE)
    private lateinit var connection: Connection

    @BeforeAll
    fun migrateAndPlant() {
        postgres.start()
        flyway(postgres, "329").migrate()
        connection = connect(postgres)
        connection.createStatement().use { statement ->
            statement.execute("SET search_path TO events")
            statement.execute("INSERT INTO venue (name, slug) VALUES ('Fixture', 'fixture')")
            listOf("soulcat-night" to "soulcat:bartenders-choice-13", "so36-night" to "so36:104528").forEach { (slug, sourceId) ->
                statement.execute(
                    "INSERT INTO event (venue_id, title, slug, event_date, source_id) " +
                        "SELECT id, 'Night', '$slug', DATE '2026-12-07', '$sourceId' FROM venue"
                )
            }
            listOf(
                Triple("soulcat-night", "EVENT_DATE", "2026-11-23"),
                Triple("soulcat-night", "END_DATE", "2026-11-24"),
                Triple("soulcat-night", "START_TIME", "19:00"),
                Triple("so36-night", "EVENT_DATE", "2026-11-30")
            ).forEach { (slug, field, from) ->
                statement.execute(
                    "INSERT INTO event_change (event_id, field, old_value, new_value) " +
                        "SELECT id, '$field', '$from', 'later' FROM event WHERE slug = '$slug'"
                )
            }
        }
        flyway(postgres, "331").migrate()
    }

    @AfterAll
    fun stop() {
        connection.close()
        postgres.stop()
    }

    @Test
    fun `only the date changes of Soulcat go`() {
        rows(
            connection,
            "SELECT e.slug || ' ' || c.field FROM events.event_change c JOIN events.event e ON e.id = c.event_id"
        ) { it.getString(1) } shouldContainExactlyInAnyOrder listOf("soulcat-night START_TIME", "so36-night EVENT_DATE")
    }
}
