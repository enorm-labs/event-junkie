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

/** Runs V315 against KØPI's night tagged HC-Punk and Punk, and Privatclub's night tagged SonicWaveArtPop. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class FoldHcPunkAndSonicWaveArtPopMigrationTest {
    private val postgres = PostgreSQLContainer(POSTGRES_TEST_IMAGE)
    private lateinit var connection: Connection

    @BeforeAll
    fun migrateAndPlant() {
        postgres.start()
        flyway(postgres, "314").migrate()
        connection = connect(postgres)
        connection.createStatement().use { statement ->
            statement.execute("SET search_path TO events")
            statement.execute("INSERT INTO venue (name, slug) VALUES ('Fixture', 'fixture')")
            statement.execute(
                "INSERT INTO genre_tag (name, slug, family) VALUES ('HC-Punk', 'hc-punk', 'punk'), ('Punk', 'punk', 'punk'), " +
                    "('Hardcore', 'hardcore', 'punk'), ('SonicWaveArtPop', 'sonicwaveartpop', NULL), ('Art-Pop', 'art-pop', 'pop')"
            )
            statement.execute(
                "INSERT INTO event (venue_id, title, slug, event_date, source_id) " +
                    "SELECT id, 'Konzert im K', 'konzert-im-k', DATE '2026-12-12', '$KOPI' FROM venue UNION ALL " +
                    "SELECT id, 'Lucy Dreams', 'lucy-dreams', DATE '2027-03-24', '$PRIVATCLUB' FROM venue"
            )
            statement.execute(
                "INSERT INTO event_genre_tag (event_id, genre_tag_id) SELECT e.id, g.id FROM event e, genre_tag g " +
                    "WHERE (e.source_id = '$KOPI' AND g.slug IN ('hc-punk', 'punk')) " +
                    "OR (e.source_id = '$PRIVATCLUB' AND g.slug = 'sonicwaveartpop')"
            )
        }
        flyway(postgres, "315").migrate()
    }

    @AfterAll
    fun stop() {
        connection.close()
        postgres.stop()
    }

    @Test
    fun `each night carries the subgenre its one-off tag named`() {
        tagsOf(KOPI) shouldContainExactlyInAnyOrder listOf("hardcore", "punk")
        tagsOf(PRIVATCLUB) shouldContainExactly listOf("art-pop")
    }

    @Test
    fun `the one-off tags are gone from the genre list`() {
        rows(connection, "SELECT count(*) FROM events.genre_tag WHERE slug IN ('hc-punk', 'sonicwaveartpop')") { it.getInt(1) }.single() shouldBe 0
    }

    private fun tagsOf(sourceId: String): List<String> =
        rows(
            connection,
            "SELECT g.slug FROM events.event_genre_tag eg JOIN events.genre_tag g ON g.id = eg.genre_tag_id " +
                "JOIN events.event e ON e.id = eg.event_id WHERE e.source_id = '$sourceId'"
        ) { it.getString(1) }

    private companion object {
        const val KOPI = "kopi:konzert-im-k"
        const val PRIVATCLUB = "privatclub:lucy-dreams"
    }
}
