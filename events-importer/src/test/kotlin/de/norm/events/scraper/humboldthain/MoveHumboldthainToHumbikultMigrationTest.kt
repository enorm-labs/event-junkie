package de.norm.events.scraper.humboldthain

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

/**
 * Runs V293 against Humboldthain's venue and events on the old host, a past one included, a Humboldthain link set by hand, and
 * another venue's row that names the old host.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class MoveHumboldthainToHumbikultMigrationTest {
    private val postgres = PostgreSQLContainer(POSTGRES_TEST_IMAGE)
    private lateinit var connection: Connection

    @BeforeAll
    fun migrateAndPlant() {
        postgres.start()
        flyway(postgres, "292").migrate()
        connection = connect(postgres)
        connection.createStatement().use { statement ->
            statement.execute("SET search_path TO events")
            statement.execute(
                "INSERT INTO venue (name, slug, website_url) VALUES ('Humboldthain Club', 'humboldthain-club', '$OLD_SITE'), " +
                    "('Other', 'other', '$OLD_SITE')"
            )
            statement.execute(
                "INSERT INTO event (venue_id, title, slug, event_date, source_id, source_url) SELECT v.id, e.t, e.t, e.d, e.s, e.u " +
                    "FROM venue v, (VALUES ('humboldthain-club', 'upcoming', DATE '2026-12-05', 'humboldthain:a-2026-12-05', '$OLD_URL'), " +
                    "('humboldthain-club', 'past', DATE '2025-03-14', 'humboldthain:b-2025-03-14', '$OLD_URL'), " +
                    "('humboldthain-club', 'by-hand', DATE '2026-12-06', 'humboldthain:c-2026-12-06', 'https://ra.co/events/1'), " +
                    "('other', 'elsewhere', DATE '2026-12-05', 'other:d', '$OLD_URL')) AS e (venue, t, d, s, u) WHERE v.slug = e.venue"
            )
        }
        flyway(postgres, "293").migrate()
    }

    @AfterAll
    fun stop() {
        connection.close()
        postgres.stop()
    }

    @Test
    fun `Humboldthain's website moves to the new host and another venue's stays`() {
        query("SELECT slug || '|' || website_url FROM events.venue ORDER BY slug") shouldContainExactly
            listOf("humboldthain-club|https://www.humbikult.com", "other|$OLD_SITE")
    }

    @Test
    fun `every Humboldthain event on the old host moves, past ones included, and no other link changes`() {
        query("SELECT slug || '|' || source_url FROM events.event ORDER BY slug") shouldContainExactly
            listOf(
                "by-hand|https://ra.co/events/1",
                "elsewhere|$OLD_URL",
                "past|https://www.humbikult.com/",
                "upcoming|https://www.humbikult.com/"
            )
    }

    private fun query(sql: String): List<String> = rows(connection, sql) { it.getString(1) }
}

private const val OLD_SITE = "https://www.humboldthain.com"
private const val OLD_URL = "$OLD_SITE/"
