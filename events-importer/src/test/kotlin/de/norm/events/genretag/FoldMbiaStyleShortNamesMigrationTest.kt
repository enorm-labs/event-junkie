package de.norm.events.genretag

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

/** Runs V373 on a night tagged `Proggy` beside `Psytrance`, and on one tagged `Fullon`, whose target does not exist yet. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class FoldMbiaStyleShortNamesMigrationTest {
    private val postgres = PostgreSQLContainer(POSTGRES_TEST_IMAGE)
    private lateinit var connection: Connection

    @BeforeAll
    fun migrateAndPlant() {
        postgres.start()
        flyway(postgres, "372").migrate()
        connection = connect(postgres)
        execute("INSERT INTO events.venue (name, slug) VALUES ('Fixture', 'fixture')")
        listOf("both", "proggy-only", "fullon-only").forEach { slug ->
            execute(
                "INSERT INTO events.event (venue_id, title, slug, event_date, source_id) " +
                    "SELECT id, 'Night', '$slug', DATE '2026-10-17', 'm_bia:$slug' FROM events.venue WHERE slug = 'fixture'"
            )
        }
        listOf("Proggy" to "proggy", "Psytrance" to "psytrance", "Fullon" to "fullon").forEach { (name, slug) ->
            execute("INSERT INTO events.genre_tag (name, slug, family) VALUES ('$name', '$slug', 'electronic') ON CONFLICT DO NOTHING")
        }
        tag("both", "proggy")
        tag("both", "psytrance")
        tag("proggy-only", "proggy")
        tag("fullon-only", "fullon")
        flyway(postgres, "373").migrate()
    }

    @AfterAll
    fun stop() {
        connection.close()
        postgres.stop()
    }

    @Test
    fun `each night keeps one tag under the name the style stands for`() {
        rows(
            connection,
            "SELECT e.slug, g.slug, g.name FROM events.event e JOIN events.event_genre_tag t ON t.event_id = e.id " +
                "JOIN events.genre_tag g ON g.id = t.genre_tag_id ORDER BY e.slug, g.slug"
        ) { "${it.getString(1)}|${it.getString(2)}|${it.getString(3)}" } shouldContainExactly
            listOf("both|psytrance|Psytrance", "fullon-only|full-on|Full-On", "proggy-only|psytrance|Psytrance")
    }

    @Test
    fun `the old tags are gone`() {
        rows(connection, "SELECT slug FROM events.genre_tag WHERE slug IN ('proggy', 'fullon')") { it.getString(1) } shouldContainExactly emptyList()
    }

    private fun tag(
        event: String,
        genre: String
    ) = execute(
        "INSERT INTO events.event_genre_tag (event_id, genre_tag_id, origin) " +
            "SELECT e.id, g.id, 'SOURCE' FROM events.event e, events.genre_tag g WHERE e.slug = '$event' AND g.slug = '$genre'"
    )

    private fun execute(sql: String) {
        connection.createStatement().use { it.execute(sql) }
    }
}
