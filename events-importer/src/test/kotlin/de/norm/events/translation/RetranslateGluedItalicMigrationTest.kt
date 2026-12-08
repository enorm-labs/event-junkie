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

/** Runs V339 against a glued italic ending, a gender form and a publisher's own text (#6206). */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class RetranslateGluedItalicMigrationTest {
    private val postgres = PostgreSQLContainer(POSTGRES_TEST_IMAGE)
    private lateinit var connection: Connection

    @BeforeAll
    fun migrateAndPlant() {
        postgres.start()
        flyway(postgres, "338").migrate()
        connection = connect(postgres)
        connection.createStatement().use { statement ->
            statement.execute("SET search_path TO events")
            statement.execute("INSERT INTO venue (name, slug) VALUES ('Fixture', 'fixture')")
            listOf(
                Triple("glued", "Die Bühne von _METALLICA_s M72 Tour.", "MACHINE"),
                Triple("gender", "Alle Künstler_innen der Nacht.", "MACHINE"),
                Triple("publisher", "Die Bühne von _METALLICA_s M72 Tour.", "PUBLISHER")
            ).forEach { (slug, text, origin) ->
                statement.execute(
                    "INSERT INTO event (venue_id, title, slug, event_date, source_id, description, description_alt, " +
                        "description_alt_language, description_alt_origin, description_alt_engine, description_alt_source_hash) " +
                        "SELECT id, 'Night', '$slug', DATE '2027-10-01', 'fixture:$slug', 'Text', '$text', " +
                        "'de', '$origin', 'anthropic:test', 'hash' FROM venue"
                )
            }
        }
        flyway(postgres, "339").migrate()
    }

    @AfterAll
    fun stop() {
        connection.close()
        postgres.stop()
    }

    @Test
    fun `only the machine translation with a glued italic ending is cleared`() {
        rows(
            connection,
            "SELECT concat_ws('|', slug, description_alt, description_alt_language, description_alt_origin, " +
                "description_alt_engine, description_alt_source_hash) FROM events.event"
        ) { it.getString(1) } shouldContainExactlyInAnyOrder
            listOf(
                "glued",
                "gender|Alle Künstler_innen der Nacht.|de|MACHINE|anthropic:test|hash",
                "publisher|Die Bühne von _METALLICA_s M72 Tour.|de|PUBLISHER|anthropic:test|hash"
            )
    }
}
