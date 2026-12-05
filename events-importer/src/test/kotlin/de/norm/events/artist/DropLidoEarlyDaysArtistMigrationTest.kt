package de.norm.events.artist

import de.norm.events.POSTGRES_TEST_IMAGE
import de.norm.events.connect
import de.norm.events.flyway
import de.norm.events.rows
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.testcontainers.postgresql.PostgreSQLContainer
import java.sql.Connection

/** Runs V318 against the party title billed by Lido alone, then again where the row is absent and where another source bills it (#5994). */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class DropLidoEarlyDaysArtistMigrationTest {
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
            EVENTS.forEach { (slug, sourceId) ->
                statement.execute(
                    "INSERT INTO event (venue_id, title, slug, event_date, source_id) " +
                        "SELECT id, 'Night', '$slug', DATE '2026-12-04', '$sourceId' FROM venue"
                )
            }
            statement.execute("INSERT INTO artist (name, slug) VALUES ('Joy Division Tribute', 'joy-division-tribute')")
        }
        plant()
        bill("joy-division-tribute", "lido-night")
        bill(SLUG, "lido-night")
        flyway(postgres, "318").migrate()
    }

    @AfterAll
    fun stop() {
        connection.close()
        postgres.stop()
    }

    @Test
    fun `the row billed only by Lido goes, and the night keeps its other act`() {
        artists().shouldBeEmpty()
        rows(connection, "SELECT count(*) FROM events.event") { it.getInt(1) }.single() shouldBe EVENTS.size
        billedOn("lido-night") shouldContainExactly listOf("joy-division-tribute")
    }

    @Test
    fun `it changes nothing where the row is absent`() {
        rerun() shouldBe 0
    }

    @Test
    fun `a row another source bills too stays, with both billings`() {
        plant()
        bill(SLUG, "lido-night")
        bill(SLUG, "privatclub-night")
        try {
            rerun() shouldBe 0
            artists() shouldContainExactly listOf(SLUG)
            billedOn("lido-night") shouldContainExactly listOf("joy-division-tribute", SLUG)
            billedOn("privatclub-night") shouldContainExactly listOf(SLUG)
        } finally {
            connection.createStatement().use { it.execute("DELETE FROM events.artist WHERE slug = '$SLUG'") }
        }
    }

    private fun plant() {
        connection.createStatement().use {
            it.execute("INSERT INTO events.artist (name, slug) VALUES ('The Early Days • Let''s Dance To Joy Division', '$SLUG')")
        }
    }

    private fun bill(
        artistSlug: String,
        eventSlug: String
    ) {
        connection.createStatement().use {
            it.execute(
                "INSERT INTO events.event_artist (event_id, artist_id, billing_order) " +
                    "SELECT e.id, a.id, (SELECT count(*) + 1 FROM events.event_artist x WHERE x.event_id = e.id) " +
                    "FROM events.event e, events.artist a WHERE e.slug = '$eventSlug' AND a.slug = '$artistSlug'"
            )
        }
    }

    /** The migration's statement again, as a later database meets it; the number of rows it deleted. */
    private fun rerun(): Int {
        connection.createStatement().use { it.execute("SET search_path TO events") }
        return rows(
            connection,
            requireNotNull(javaClass.getResource("/db/migration/V318__drop_lido_early_days_party_title_artist.sql")).readText()
        ) { it.getInt(1) }.single()
    }

    private fun artists(): List<String> = rows(connection, "SELECT slug FROM events.artist WHERE slug = '$SLUG'") { it.getString(1) }

    private fun billedOn(eventSlug: String): List<String> =
        rows(
            connection,
            "SELECT a.slug FROM events.event_artist ea JOIN events.artist a ON a.id = ea.artist_id " +
                "JOIN events.event e ON e.id = ea.event_id WHERE e.slug = '$eventSlug' ORDER BY a.slug"
        ) { it.getString(1) }

    private companion object {
        const val SLUG = "the-early-days-let-s-dance-to-joy-division"
        val EVENTS = listOf("lido-night" to "lido:2026-12-04-the-early-days", "privatclub-night" to "privatclub:early-days")
    }
}
