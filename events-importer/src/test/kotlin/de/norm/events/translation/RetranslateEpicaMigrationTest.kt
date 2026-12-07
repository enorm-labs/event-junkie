package de.norm.events.translation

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

private const val EPICA = "2027-10-01-admiralspalast-epica-the-symphonic-synergy-tour-2027"

/** Runs V330 against Epica's broken translation and another event's sound one (#6155). */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class RetranslateEpicaMigrationTest {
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
            listOf(EPICA, "2027-10-02-admiralspalast-other").forEach { slug ->
                statement.execute(
                    "INSERT INTO event (venue_id, title, slug, event_date, source_id, description, description_alt, " +
                        "description_alt_language, description_alt_origin, description_alt_engine, description_alt_source_hash) " +
                        "SELECT id, 'Night', '$slug', DATE '2027-10-01', 'admiralspalast:$slug', 'Text', 'Übersetzung', " +
                        "'de', 'MACHINE', 'anthropic:test', 'hash' FROM venue"
                )
            }
        }
        flyway(postgres, "330").migrate()
    }

    @AfterAll
    fun stop() {
        connection.close()
        postgres.stop()
    }

    @Test
    fun `only Epica loses its translation, so the next run translates it again`() {
        rows(
            connection,
            "SELECT concat_ws('|', slug, description_alt, description_alt_language, description_alt_origin, " +
                "description_alt_engine, description_alt_source_hash) FROM events.event"
        ) { it.getString(1) } shouldContainExactlyInAnyOrder
            listOf(EPICA, "2027-10-02-admiralspalast-other|Übersetzung|de|MACHINE|anthropic:test|hash")
    }
}
