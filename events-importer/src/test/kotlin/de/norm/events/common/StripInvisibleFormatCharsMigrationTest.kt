package de.norm.events.common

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

/** Runs V296 against the names and titles production held, and a clean row of each it must not touch. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class StripInvisibleFormatCharsMigrationTest {
    private val postgres = PostgreSQLContainer(POSTGRES_TEST_IMAGE)
    private lateinit var connection: Connection

    @BeforeAll
    fun migrateAndPlant() {
        postgres.start()
        flyway(postgres, "295").migrate()
        connection = connect(postgres)
        connection.createStatement().use { statement ->
            statement.execute("SET search_path TO events")
            statement.execute("INSERT INTO venue (name, slug) VALUES ('Fixture', 'fixture')")
            statement.execute(
                "INSERT INTO artist (name, slug) VALUES ('\u2060Miro Pajic', 'miro-pajic'), " +
                    "('\u2060\u2060C‘est Clerc', 'c-est-clerc'), ('Clean Act', 'clean-act')"
            )
            statement.execute("INSERT INTO promoter (name, slug) VALUES ('Loooop\uFEFF', 'loooop'), ('Clean Promoter', 'clean-promoter')")
            statement.execute(
                "INSERT INTO event (venue_id, title, subtitle, slug, event_date, source_id) SELECT id, t, s, v.slug, DATE '2027-04-02', src FROM venue, " +
                    "(VALUES ('UNPLUGGED - Das Wohnzimmer\u00ADkonzert', NULL, 'a', 'x:1'), " +
                    "('Night', 'Jean-\u00ADLuc\u200B', 'b', 'x:2'), ('Clean Night', NULL, 'c', 'x:3')) v(t, s, slug, src)"
            )
        }
        flyway(postgres, "296").migrate()
    }

    @AfterAll
    fun stop() {
        connection.close()
        postgres.stop()
    }

    @Test
    fun `artist and promoter names lose the characters and keep their slugs`() {
        rows(connection, "SELECT slug || '|' || name FROM events.artist ORDER BY slug") { it.getString(1) } shouldContainExactly
            listOf("c-est-clerc|C‘est Clerc", "clean-act|Clean Act", "miro-pajic|Miro Pajic")
        rows(connection, "SELECT slug || '|' || name FROM events.promoter ORDER BY slug") { it.getString(1) } shouldContainExactly
            listOf("clean-promoter|Clean Promoter", "loooop|Loooop")
    }

    @Test
    fun `event titles and subtitles lose the characters and a null subtitle stays null`() {
        rows(connection, "SELECT title || '|' || COALESCE(subtitle, 'null') FROM events.event ORDER BY slug") { it.getString(1) } shouldContainExactly
            listOf("UNPLUGGED - Das Wohnzimmerkonzert|null", "Night|Jean-Luc", "Clean Night|null")
    }
}
