package de.norm.events.scraper.studioiiii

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
import java.sql.Statement

/**
 * Runs V308 against the 3 December night (#5841), with its two credit rows and its `DIRECTED BY` description, and against a
 * night at another venue with the same description and an act of its own, which both stay.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class StudioIiiiFilmScreeningCreditsMigrationTest {
    private val postgres = PostgreSQLContainer(POSTGRES_TEST_IMAGE)
    private lateinit var connection: Connection

    @BeforeAll
    fun migrateAndPlant() {
        postgres.start()
        flyway(postgres, "307").migrate()
        connection = connect(postgres)
        connection.createStatement().use { statement ->
            statement.execute("SET search_path TO events")
            statement.execute("INSERT INTO venue (name, slug) VALUES ('Fixture', 'fixture')")
            plantEvent(statement, "2026-12-03-studio-iiii-gmbh-bar-night", "studio_iiii:2026-12-03-gmbh-bar-night", "DIRECTED BY")
            plantEvent(statement, "2026-12-04-elsewhere", "kater:2026-12-04-elsewhere", "DIRECTED BY")
            bill(statement, "gmbh-presents-hard-copy-film-screening", "2026-12-03-studio-iiii-gmbh-bar-night")
            bill(statement, "roshan-bayesteh-starring-lamin-leroy-gibba", "2026-12-03-studio-iiii-gmbh-bar-night")
            bill(statement, "roshan-bayesteh-starring-lamin-leroy-gibba-elsewhere", "2026-12-04-elsewhere")
        }
        flyway(postgres, "308").migrate()
    }

    private fun plantEvent(
        statement: Statement,
        slug: String,
        sourceId: String,
        description: String
    ) {
        statement.execute(
            "INSERT INTO event (venue_id, title, slug, event_date, source_id, description) " +
                "SELECT id, 'NIGHT', '$slug', DATE '2026-12-03', '$sourceId', '$description' FROM venue"
        )
    }

    private fun bill(
        statement: Statement,
        artistSlug: String,
        eventSlug: String
    ) {
        statement.execute("INSERT INTO artist (name, slug) VALUES ('$artistSlug', '$artistSlug')")
        statement.execute(
            "INSERT INTO event_artist (event_id, artist_id) SELECT e.id, a.id FROM event e, artist a WHERE e.slug = '$eventSlug' AND a.slug = '$artistSlug'"
        )
    }

    @AfterAll
    fun stop() {
        connection.close()
        postgres.stop()
    }

    @Test
    fun `both credit rows are gone and an artist billed elsewhere stays`() {
        rows(connection, "SELECT slug FROM events.artist") { it.getString(1) } shouldContainExactly
            listOf("roshan-bayesteh-starring-lamin-leroy-gibba-elsewhere")
    }

    @Test
    fun `the night's description holds both credit lines and another night keeps its own`() {
        rows(connection, "SELECT slug || '|' || description FROM events.event") { it.getString(1) } shouldContainExactlyInAnyOrder
            listOf(
                "2026-12-03-studio-iiii-gmbh-bar-night|GMBH PRESENTS „HARD COPY“ FILM SCREENING\nDIRECTED BY ROSHAN BAYESTEH STARRING LAMIN LEROY GIBBA",
                "2026-12-04-elsewhere|DIRECTED BY"
            )
    }
}
