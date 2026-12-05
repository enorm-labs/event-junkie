package de.norm.events.artist

import de.norm.events.POSTGRES_TEST_IMAGE
import de.norm.events.connect
import de.norm.events.flyway
import de.norm.events.rows
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.testcontainers.postgresql.PostgreSQLContainer
import java.sql.Connection

/** Runs V317 against the four shouted rows, a row renamed by hand, and a shouted name on another slug (#5988). */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class TitleCaseOrwohausArtistsMigrationTest {
    private val postgres = PostgreSQLContainer(POSTGRES_TEST_IMAGE)
    private lateinit var connection: Connection

    @BeforeAll
    fun migrateAndPlant() {
        postgres.start()
        flyway(postgres, "316").migrate()
        connection = connect(postgres)
        connection.createStatement().use { statement ->
            statement.execute("SET search_path TO events")
            statement.execute("INSERT INTO venue (name, slug) VALUES ('Fixture', 'fixture')")
            statement.execute(
                "INSERT INTO event (venue_id, title, slug, event_date, source_id) " +
                    "SELECT id, 'Night', 'night', DATE '2026-12-04', 'orwohaus:night' FROM venue"
            )
            PLANTED.forEach { (slug, name) -> statement.execute("INSERT INTO artist (name, slug) VALUES ('$name', '$slug')") }
            statement.execute(
                "INSERT INTO event_artist (event_id, artist_id, billing_order) " +
                    "SELECT e.id, a.id, row_number() OVER (ORDER BY a.slug) FROM event e, artist a"
            )
        }
        flyway(postgres, "317").migrate()
    }

    @AfterAll
    fun stop() {
        connection.close()
        postgres.stop()
    }

    @Test
    fun `the four shouted names are title-cased and keep their slugs`() {
        names("bolzer", "panzerfaust", "detresse", "phosphorus") shouldContainExactly
            listOf("bolzer|Bölzer", "detresse|Detresse", "panzerfaust|Panzerfaust", "phosphorus|Phosphorus")
    }

    @Test
    fun `a shouted name on another slug stays`() {
        names("detresse-fr", "schammasch") shouldContainExactly listOf("detresse-fr|DETRESSE", "schammasch|SCHAMMASCH")
    }

    @Test
    fun `every act is still billed on the night`() {
        rows(connection, "SELECT count(*) FROM events.event_artist") { it.getInt(1) }.single() shouldBe PLANTED.size
    }

    @Test
    fun `a row renamed by hand keeps its name`() {
        connection.createStatement().use { it.execute("UPDATE events.artist SET name = 'Phosphorus (DE)' WHERE slug = 'phosphorus'") }
        try {
            rerun()
            names("phosphorus") shouldContainExactly listOf("phosphorus|Phosphorus (DE)")
        } finally {
            connection.createStatement().use { it.execute("UPDATE events.artist SET name = 'Phosphorus' WHERE slug = 'phosphorus'") }
        }
    }

    @Test
    fun `it changes nothing where the rows are absent or renamed already`() {
        rerun() shouldBe 0
    }

    /** The migration's statement again, as a database that lacks the shouted rows meets it; the count of rows it changed. */
    private fun rerun(): Int =
        connection.createStatement().use { statement ->
            statement.execute("SET search_path TO events")
            statement.executeUpdate(
                requireNotNull(javaClass.getResource("/db/migration/V317__title_case_four_orwohaus_artists.sql")).readText()
            )
        }

    private fun names(vararg slugs: String): List<String> =
        rows(
            connection,
            "SELECT concat_ws('|', slug, name) FROM events.artist WHERE slug IN (${slugs.joinToString { "'$it'" }}) ORDER BY slug"
        ) { it.getString(1) }

    private companion object {
        val PLANTED =
            listOf(
                "bolzer" to "BÖLZER",
                "panzerfaust" to "PANZERFAUST",
                "detresse" to "DETRESSE",
                "phosphorus" to "PHOSPHORUS",
                "detresse-fr" to "DETRESSE",
                "schammasch" to "SCHAMMASCH"
            )
    }
}
