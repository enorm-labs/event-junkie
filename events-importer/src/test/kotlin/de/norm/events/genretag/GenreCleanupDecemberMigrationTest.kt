package de.norm.events.genretag

import de.norm.events.POSTGRES_TEST_IMAGE
import de.norm.events.connect
import de.norm.events.flyway
import de.norm.events.rows
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.testcontainers.postgresql.PostgreSQLContainer
import java.sql.Connection

/** Runs V404 against nights that carry a dropped tag, a folded tag beside its survivor, or a folded tag with no survivor. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class GenreCleanupDecemberMigrationTest {
    private val postgres = PostgreSQLContainer(POSTGRES_TEST_IMAGE)
    private lateinit var connection: Connection

    @BeforeAll
    fun migrateAndPlant() {
        postgres.start()
        flyway(postgres, "403").migrate()
        connection = connect(postgres)
        connection.createStatement().use { statement ->
            statement.execute("SET search_path TO events")
            statement.execute("INSERT INTO venue (name, slug) VALUES ('Fixture', 'fixture')")
            statement.execute(
                "INSERT INTO genre_tag (name, slug, family) VALUES " +
                    "('Metal', 'metal', 'metal'), ('BlackmetalPunk', 'blackmetalpunk', NULL), " +
                    "('Melodic-Black', 'melodic-black', 'electronic'), ('Techno', 'techno', 'electronic'), " +
                    "('Industial', 'industial', NULL), ('Jazz', 'jazz', 'jazz-blues'), ('Hendrix', 'hendrix', NULL), " +
                    "('Weltmusik', 'weltmusik', NULL), ('Weltmusik Brasil', 'weltmusik-brasil', NULL), ('House', 'house', 'electronic'), " +
                    "('Cozy', 'cozy', NULL), ('Eclectic', 'eclectic', NULL)"
            )
            statement.execute(
                "INSERT INTO event (venue_id, title, slug, event_date, source_id) " +
                    "SELECT id, 'Metal', 'metal', DATE '2027-01-12', '$METAL' FROM venue UNION ALL " +
                    "SELECT id, 'Industrial', 'industrial', DATE '2027-01-13', '$INDUSTRIAL' FROM venue UNION ALL " +
                    "SELECT id, 'Hendrix', 'hendrix', DATE '2027-01-14', '$HENDRIX' FROM venue UNION ALL " +
                    "SELECT id, 'World', 'world', DATE '2027-01-15', '$WORLD' FROM venue UNION ALL " +
                    "SELECT id, 'Dream House', 'dream-house', DATE '2027-01-16', '$DREAM' FROM venue"
            )
            statement.execute(
                "INSERT INTO event_genre_tag (event_id, genre_tag_id) SELECT e.id, g.id FROM event e, genre_tag g " +
                    "WHERE (e.source_id = '$METAL' AND g.slug IN ('metal', 'blackmetalpunk', 'melodic-black')) " +
                    "OR (e.source_id = '$INDUSTRIAL' AND g.slug IN ('techno', 'industial')) " +
                    "OR (e.source_id = '$HENDRIX' AND g.slug IN ('jazz', 'hendrix')) " +
                    "OR (e.source_id = '$WORLD' AND g.slug IN ('jazz', 'weltmusik', 'weltmusik-brasil')) " +
                    "OR (e.source_id = '$DREAM' AND g.slug IN ('house', 'cozy', 'eclectic'))"
            )
        }
        flyway(postgres, "404").migrate()
    }

    @AfterAll
    fun stop() {
        connection.close()
        postgres.stop()
    }

    @Test
    fun `each folded tag becomes its survivor, once per night`() {
        tagsOf(METAL) shouldContainExactly listOf("metal")
    }

    @Test
    fun `a folded tag with no survivor is renamed onto it`() {
        tagsOf(INDUSTRIAL) shouldContainExactlyInAnyOrder listOf("techno", "industrial")
        tagsOf(WORLD) shouldContainExactlyInAnyOrder listOf("jazz", "world-music")
        rows(connection, "SELECT name || ' ' || family FROM events.genre_tag WHERE slug IN ('industrial', 'world-music') ORDER BY slug") {
            it.getString(1)
        } shouldContainExactly listOf("Industrial wave", "World Music latin-world")
    }

    @Test
    fun `a dropped tag leaves the night's real genres alone`() {
        tagsOf(HENDRIX) shouldContainExactly listOf("jazz")
        tagsOf(DREAM) shouldContainExactly listOf("house")
    }

    @Test
    fun `the dropped and folded tags are gone from the genre list`() {
        rows(
            connection,
            "SELECT slug FROM events.genre_tag WHERE slug IN ('blackmetalpunk', 'melodic-black', 'industial', 'hendrix', " +
                "'weltmusik', 'weltmusik-brasil', 'cozy', 'eclectic')"
        ) { it.getString(1) }.shouldBeEmpty()
    }

    private fun tagsOf(sourceId: String): List<String> =
        rows(
            connection,
            "SELECT g.slug FROM events.event_genre_tag eg JOIN events.genre_tag g ON g.id = eg.genre_tag_id " +
                "JOIN events.event e ON e.id = eg.event_id WHERE e.source_id = '$sourceId'"
        ) { it.getString(1) }

    private companion object {
        const val METAL = "fixture:metal"
        const val INDUSTRIAL = "fixture:industrial"
        const val HENDRIX = "fixture:hendrix"
        const val WORLD = "fixture:world"
        const val DREAM = "fixture:dream"
    }
}
