package de.norm.events.account

import de.norm.events.POSTGRES_TEST_IMAGE
import de.norm.events.connect
import de.norm.events.flyway
import de.norm.events.rows
import io.kotest.matchers.collections.shouldContainExactly
import org.junit.jupiter.api.Test
import org.testcontainers.postgresql.PostgreSQLContainer

/** Runs V384 against one report of each kind, and one whose event is already gone. */
class KeepReportedTitleMigrationTest {
    @Test
    fun `it fills the name of every page that still exists`() {
        PostgreSQLContainer(POSTGRES_TEST_IMAGE).use { postgres ->
            postgres.start()
            flyway(postgres, "383").migrate()
            connect(postgres).use { connection ->
                connection.createStatement().use { SEED.forEach(it::execute) }
                flyway(postgres, "384").migrate()
                rows(connection, "SELECT concat(kind, '|', coalesce(subject_title, '-')) FROM accounts.report ORDER BY kind, subject_id") {
                    it.getString(1)
                }
            } shouldContainExactly listOf("artist|Ada", "event|Tonight", "event|-", "promoter|Night Shift", "venue|Club")
        }
    }

    private companion object {
        const val ACCOUNT = "'00000000-0000-4000-8000-000000000001'"
        val SEED =
            listOf(
                "INSERT INTO events.venue (name, slug) VALUES ('Club', 'club')",
                "INSERT INTO events.artist (name, slug) VALUES ('Ada', 'ada')",
                "INSERT INTO events.promoter (name, slug) VALUES ('Night Shift', 'night-shift')",
                "INSERT INTO events.event (venue_id, title, event_type, slug, event_date, source_id) " +
                    "SELECT id, 'Tonight', 'CONCERT', 'tonight', DATE '2026-12-30', 'manual:tonight' FROM events.venue WHERE slug = 'club'",
                "INSERT INTO accounts.account (id, email, locale) VALUES ($ACCOUNT, 'one@example.de', 'de')",
                "INSERT INTO accounts.report (account_id, kind, subject_id, problems) " +
                    "SELECT $ACCOUNT::uuid, 'event', id, ARRAY ['TITLE'] FROM events.event WHERE slug = 'tonight' " +
                    "UNION ALL SELECT $ACCOUNT::uuid, 'event', 999999, ARRAY ['TITLE'] " +
                    "UNION ALL SELECT $ACCOUNT::uuid, 'artist', id, ARRAY ['NAME'] FROM events.artist WHERE slug = 'ada' " +
                    "UNION ALL SELECT $ACCOUNT::uuid, 'promoter', id, ARRAY ['NAME'] FROM events.promoter WHERE slug = 'night-shift' " +
                    "UNION ALL SELECT $ACCOUNT::uuid, 'venue', id, ARRAY ['NAME'] FROM events.venue WHERE slug = 'club'"
            )
    }
}
