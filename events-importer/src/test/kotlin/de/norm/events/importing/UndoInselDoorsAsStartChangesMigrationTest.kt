package de.norm.events.importing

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

/**
 * Runs V306 against four Insel nights and one at another venue, each with a START_TIME change: the 12-01 doors-as-start change
 * is undone, a pinned start, an older change and another venue's change are kept.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class UndoInselDoorsAsStartChangesMigrationTest {
    private val postgres = PostgreSQLContainer(POSTGRES_TEST_IMAGE)
    private lateinit var connection: Connection

    @BeforeAll
    fun migrateAndPlant() {
        postgres.start()
        flyway(postgres, "305").migrate()
        connection = connect(postgres)
        connection.createStatement().use { statement ->
            statement.execute("SET search_path TO events")
            statement.execute("INSERT INTO venue (name, slug) VALUES ('Fixture', 'fixture')")
            plant(statement, "insel:2026-12-10-fliegende-haie", seenAt = "2026-12-01 17:46:25+00")
            plant(statement, "insel:2026-12-12-pinned", seenAt = "2026-12-01 17:46:25+00", pinned = true)
            plant(statement, "insel:2026-12-13-older", seenAt = "2026-11-20 12:00:00+00")
            plant(statement, "festsaal:2026-12-14-elsewhere", seenAt = "2026-12-01 17:46:25+00")
        }
        flyway(postgres, "306").migrate()
    }

    /** A night stored with start 19:00 and no doors, and the change that moved its start from 20:00. */
    private fun plant(
        statement: java.sql.Statement,
        sourceId: String,
        seenAt: String,
        pinned: Boolean = false
    ) {
        val pins = if (pinned) "ARRAY['startTime']" else "'{}'::text[]"
        statement.execute(
            "INSERT INTO event (venue_id, title, slug, event_date, source_id, start_time, pinned_fields) " +
                "SELECT id, '$sourceId', '${sourceId.replace(':', '-')}', DATE '2026-12-10', '$sourceId', TIME '19:00', $pins FROM venue"
        )
        statement.execute(
            "INSERT INTO event_change (event_id, field, old_value, new_value, seen_at) " +
                "SELECT id, 'START_TIME', '20:00', '19:00', TIMESTAMPTZ '$seenAt' FROM event WHERE source_id = '$sourceId'"
        )
    }

    @AfterAll
    fun stop() {
        connection.close()
        postgres.stop()
    }

    @Test
    fun `only the unpinned Insel night changed since 12-01 gets its start back`() {
        rows(connection, "SELECT source_id || '|' || start_time FROM events.event") { it.getString(1) } shouldContainExactlyInAnyOrder
            listOf(
                "insel:2026-12-10-fliegende-haie|20:00:00",
                "insel:2026-12-12-pinned|19:00:00",
                "insel:2026-12-13-older|19:00:00",
                "festsaal:2026-12-14-elsewhere|19:00:00"
            )
    }

    @Test
    fun `only its change is deleted`() {
        rows(
            connection,
            "SELECT e.source_id FROM events.event_change c JOIN events.event e ON e.id = c.event_id"
        ) { it.getString(1) } shouldContainExactlyInAnyOrder
            listOf("insel:2026-12-12-pinned", "insel:2026-12-13-older", "festsaal:2026-12-14-elsewhere")
    }
}
