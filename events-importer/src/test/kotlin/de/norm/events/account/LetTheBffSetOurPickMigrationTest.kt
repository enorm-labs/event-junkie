package de.norm.events.account

import de.norm.events.POSTGRES_TEST_IMAGE
import de.norm.events.connect
import de.norm.events.flyway
import de.norm.events.rows
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.Test
import org.testcontainers.postgresql.PostgreSQLContainer
import java.sql.SQLException

/** Runs V379 (#7025): as `bff`, an update of `featured_until` works, and one of any other column of the event is refused. */
class LetTheBffSetOurPickMigrationTest {
    @Test
    fun `the bff role updates the pick and nothing else of an event`() {
        PostgreSQLContainer(POSTGRES_TEST_IMAGE).use { postgres ->
            postgres.start()
            flyway(postgres, "379").migrate()
            connect(postgres).use { connection ->
                connection.createStatement().use {
                    it.execute("INSERT INTO events.venue (name, slug) VALUES ('Club', 'club')")
                    it.execute(
                        "INSERT INTO events.event (venue_id, title, event_type, slug, event_date, source_id) " +
                            "SELECT id, 'Night', 'CONCERT', 'night', DATE '2026-12-24', 'night' FROM events.venue"
                    )
                    it.execute("SET ROLE bff")
                    it.execute("UPDATE events.event SET featured_until = TIMESTAMPTZ '2026-12-25 00:00+01' WHERE slug = 'night'")
                }
                rows(connection, "SELECT featured_until IS NOT NULL FROM events.event") { it.getBoolean(1) } shouldBe listOf(true)

                val refused = shouldThrow<SQLException> { connection.createStatement().use { it.execute("UPDATE events.event SET title = 'Other'") } }
                refused.message shouldContain "permission denied"
                rows(connection, "SELECT can_pick_featured FROM accounts.account") { it.getBoolean(1) } shouldBe emptyList()
            }
        }
    }
}
