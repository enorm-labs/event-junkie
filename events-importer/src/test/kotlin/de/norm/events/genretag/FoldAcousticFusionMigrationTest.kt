package de.norm.events.genretag

import de.norm.events.POSTGRES_TEST_IMAGE
import de.norm.events.connect
import de.norm.events.flyway
import de.norm.events.rows
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.testcontainers.postgresql.PostgreSQLContainer
import java.sql.Connection

/** Runs V336 against one night tagged Acoustic Fusion and one tagged both Acoustic Fusion and Fusion. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class FoldAcousticFusionMigrationTest {
    private val postgres = PostgreSQLContainer(POSTGRES_TEST_IMAGE)
    private lateinit var connection: Connection

    @BeforeAll
    fun migrateAndPlant() {
        postgres.start()
        flyway(postgres, "334").migrate()
        connection = connect(postgres)
        connection.createStatement().use { statement ->
            statement.execute("SET search_path TO events")
            statement.execute("INSERT INTO venue (name, slug) VALUES ('Fixture', 'fixture')")
            statement.execute(
                "INSERT INTO genre_tag (name, slug, family) VALUES ('Acoustic Fusion', 'acoustic-fusion', 'jazz-blues'), " +
                    "('Fusion', 'fusion', 'jazz-blues'), ('Jazz', 'jazz', 'jazz-blues')"
            )
            statement.execute(
                "INSERT INTO event (venue_id, title, slug, event_date, source_id) " +
                    "SELECT id, 'Trio', 'trio', DATE '2026-12-12', '$ONLY_OLD' FROM venue UNION ALL " +
                    "SELECT id, 'Quartett', 'quartett', DATE '2026-12-13', '$BOTH' FROM venue"
            )
            statement.execute(
                "INSERT INTO event_genre_tag (event_id, genre_tag_id) SELECT e.id, g.id FROM event e, genre_tag g " +
                    "WHERE (e.source_id = '$ONLY_OLD' AND g.slug IN ('acoustic-fusion', 'jazz')) " +
                    "OR (e.source_id = '$BOTH' AND g.slug IN ('acoustic-fusion', 'fusion'))"
            )
        }
        flyway(postgres, "336").migrate()
    }

    @AfterAll
    fun stop() {
        connection.close()
        postgres.stop()
    }

    @Test
    fun `each night carries Fusion once in place of Acoustic Fusion`() {
        tagsOf(ONLY_OLD) shouldContainExactlyInAnyOrder listOf("fusion", "jazz")
        tagsOf(BOTH) shouldContainExactly listOf("fusion")
    }

    @Test
    fun `the one-off tag is gone from the genre list`() {
        rows(connection, "SELECT count(*) FROM events.genre_tag WHERE slug = 'acoustic-fusion'") { it.getInt(1) }.single() shouldBe 0
    }

    private fun tagsOf(sourceId: String): List<String> =
        rows(
            connection,
            "SELECT g.slug FROM events.event_genre_tag eg JOIN events.genre_tag g ON g.id = eg.genre_tag_id " +
                "JOIN events.event e ON e.id = eg.event_id WHERE e.source_id = '$sourceId'"
        ) { it.getString(1) }

    private companion object {
        const val ONLY_OLD = "fixture:trio"
        const val BOTH = "fixture:quartett"
    }
}
