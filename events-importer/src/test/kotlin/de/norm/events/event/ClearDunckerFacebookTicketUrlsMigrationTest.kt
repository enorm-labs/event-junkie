package de.norm.events.event

import de.norm.events.POSTGRES_TEST_IMAGE
import de.norm.events.connect
import de.norm.events.flyway
import de.norm.events.rows
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.testcontainers.postgresql.PostgreSQLContainer
import java.sql.Connection

/** Runs V332 against Facebook and other ticket links at Duncker and at another source. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ClearDunckerFacebookTicketUrlsMigrationTest {
    private val postgres = PostgreSQLContainer(POSTGRES_TEST_IMAGE)
    private lateinit var connection: Connection

    @BeforeAll
    fun migrateAndPlant() {
        postgres.start()
        flyway(postgres, "331").migrate()
        connection = connect(postgres)
        connection.createStatement().use { statement ->
            statement.execute("SET search_path TO events")
            statement.execute("INSERT INTO venue (name, slug) VALUES ('Fixture', 'fixture')")
            listOf(
                Triple("duncker-facebook", "duncker:1134071679479786", "https://www.facebook.com/events/1134071679479786"),
                Triple("duncker-shop", "duncker:2026-12-12-dark-monday", "https://tickets.example.de/dark-monday"),
                Triple("so36-facebook", "so36:104528", "https://facebook.com/events/104528")
            ).forEach { (slug, sourceId, ticketUrl) ->
                statement.execute(
                    "INSERT INTO event (venue_id, title, slug, event_date, source_id, ticket_url) " +
                        "SELECT id, 'Night', '$slug', DATE '2026-12-11', '$sourceId', '$ticketUrl' FROM venue"
                )
            }
        }
        flyway(postgres, "332").migrate()
    }

    @AfterAll
    fun stop() {
        connection.close()
        postgres.stop()
    }

    @Test
    fun `only the Facebook ticket link of a Duncker row goes`() {
        rows(
            connection,
            "SELECT slug || ' ' || coalesce(ticket_url, '-') FROM events.event"
        ) { it.getString(1) } shouldContainExactlyInAnyOrder
            listOf(
                "duncker-facebook -",
                "duncker-shop https://tickets.example.de/dark-monday",
                "so36-facebook https://facebook.com/events/104528"
            )
    }
}
