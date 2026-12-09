package de.norm.events.genretag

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

/** Runs V341 against Latin nights whose genre text names cumbia, salsa, another Latin style, or a pin. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class CumbiaSalsaSubgenreMigrationTest {
    private val postgres = PostgreSQLContainer(POSTGRES_TEST_IMAGE)
    private lateinit var connection: Connection

    @BeforeAll
    fun migrateAndPlant() {
        postgres.start()
        flyway(postgres, "339").migrate()
        connection = connect(postgres)
        connection.createStatement().use { statement ->
            statement.execute("SET search_path TO events")
            statement.execute("INSERT INTO venue (name, slug) VALUES ('Fixture', 'fixture')")
            statement.execute(
                "INSERT INTO genre_tag (name, slug, family) VALUES ('Latin', 'latin', 'latin-world'), ('Funk', 'funk', 'soul-funk')"
            )
            statement.execute(
                "INSERT INTO event (venue_id, title, slug, event_date, source_id, genre, pinned_fields) " +
                    "SELECT id, 'Cumbia', 'cumbia', DATE '2026-12-12', '$CUMBIA', 'Psychedelic Cumbia', '{}'::text[] FROM venue UNION ALL " +
                    "SELECT id, 'Both', 'both', DATE '2026-12-13', '$BOTH', 'Brazil, Salsa, Cumbia, Funk Latino', '{}' FROM venue UNION ALL " +
                    "SELECT id, 'Havanna', 'havanna', DATE '2026-12-14', '$HAVANNA', 'Salsa, Merengue, Bachata', '{}' FROM venue UNION ALL " +
                    "SELECT id, 'Roots', 'roots', DATE '2026-12-15', '$ROOTS', 'Cumbia, Salsa, Latin Roots', '{}' FROM venue UNION ALL " +
                    "SELECT id, 'Reggaeton', 'reggaeton', DATE '2026-12-16', '$REGGAETON', 'Reggaeton, Latin-Pop', '{}' FROM venue UNION ALL " +
                    "SELECT id, 'Pinned', 'pinned', DATE '2026-12-17', '$PINNED', 'Salsa', '{genres}' FROM venue UNION ALL " +
                    "SELECT id, 'Derived', 'derived', DATE '2026-12-18', '$DERIVED', 'Salsa', '{}' FROM venue"
            )
            statement.execute(
                "INSERT INTO event_genre_tag (event_id, genre_tag_id, origin) SELECT e.id, g.id, " +
                    "CASE WHEN e.source_id = '$DERIVED' THEN 'DESCRIPTION' ELSE 'SOURCE' END FROM event e, genre_tag g " +
                    "WHERE g.slug = 'latin' OR (e.source_id = '$BOTH' AND g.slug = 'funk')"
            )
        }
        flyway(postgres, "341").migrate()
    }

    @AfterAll
    fun stop() {
        connection.close()
        postgres.stop()
    }

    @Test
    fun `a night whose only Latin style is cumbia or salsa trades Latin for the subgenre`() {
        tagsOf(CUMBIA) shouldContainExactly listOf("cumbia")
        tagsOf(BOTH) shouldContainExactlyInAnyOrder listOf("cumbia", "salsa", "funk")
    }

    @Test
    fun `a night that names another Latin style keeps Latin beside the subgenre`() {
        tagsOf(HAVANNA) shouldContainExactlyInAnyOrder listOf("salsa", "latin")
        tagsOf(ROOTS) shouldContainExactlyInAnyOrder listOf("cumbia", "salsa", "latin")
        tagsOf(REGGAETON) shouldContainExactly listOf("latin")
    }

    @Test
    fun `a pinned night and a derived tag stay as they were`() {
        tagsOf(PINNED) shouldContainExactly listOf("latin")
        tagsOf(DERIVED) shouldContainExactly listOf("latin")
    }

    @Test
    fun `the new tags sit in the Latin family`() {
        rows(connection, "SELECT slug || ':' || family FROM events.genre_tag WHERE slug IN ('cumbia', 'salsa')") {
            it.getString(1)
        } shouldContainExactlyInAnyOrder listOf("cumbia:latin-world", "salsa:latin-world")
    }

    private fun tagsOf(sourceId: String): List<String> =
        rows(
            connection,
            "SELECT g.slug FROM events.event_genre_tag eg JOIN events.genre_tag g ON g.id = eg.genre_tag_id " +
                "JOIN events.event e ON e.id = eg.event_id WHERE e.source_id = '$sourceId'"
        ) { it.getString(1) }

    private companion object {
        const val CUMBIA = "fixture:cumbia"
        const val BOTH = "fixture:both"
        const val HAVANNA = "fixture:havanna"
        const val ROOTS = "fixture:roots"
        const val REGGAETON = "fixture:reggaeton"
        const val PINNED = "fixture:pinned"
        const val DERIVED = "fixture:derived"
    }
}
