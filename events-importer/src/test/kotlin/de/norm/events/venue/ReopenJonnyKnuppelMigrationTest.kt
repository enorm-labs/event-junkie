package de.norm.events.venue

import de.norm.events.POSTGRES_TEST_IMAGE
import de.norm.events.connect
import de.norm.events.flyway
import de.norm.events.rows
import io.kotest.matchers.collections.shouldContainExactly
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.testcontainers.postgresql.PostgreSQLContainer
import java.sql.Connection

/** Runs V294 against Jonny Knüppel, closed as V119 left it, and another closed venue it must not touch (#5664). */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ReopenJonnyKnuppelMigrationTest {
    private val postgres = PostgreSQLContainer(POSTGRES_TEST_IMAGE)
    private lateinit var connection: Connection

    @BeforeAll
    fun migrateAndPlant() {
        postgres.start()
        flyway(postgres, "292").migrate()
        connection = connect(postgres)
        connection.createStatement().use { statement ->
            statement.execute("SET search_path TO events")
            statement.execute(
                "INSERT INTO venue (name, slug, closed_on) VALUES ('Jonny Knüppel', 'jonny-knuppel', DATE '2026-10-31'), " +
                    "('Fixture', 'fixture', DATE '2026-09-30')"
            )
        }
        flyway(postgres, "294").migrate()
    }

    @AfterAll
    fun stop() {
        connection.close()
        postgres.stop()
    }

    @Test
    fun `Jonny Knüppel is open again and another venue keeps its closing date`() {
        rows(connection, "SELECT slug || '|' || COALESCE(closed_on::text, 'open') FROM events.venue ORDER BY slug") { it.getString(1) } shouldContainExactly
            listOf("fixture|2026-09-30", "jonny-knuppel|open")
    }
}
