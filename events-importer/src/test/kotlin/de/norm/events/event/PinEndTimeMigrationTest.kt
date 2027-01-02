package de.norm.events.event

import de.norm.events.POSTGRES_TEST_IMAGE
import de.norm.events.connect
import de.norm.events.execute
import de.norm.events.flyway
import de.norm.events.rows
import io.kotest.matchers.collections.shouldContainExactly
import org.junit.jupiter.api.Test
import org.testcontainers.postgresql.PostgreSQLContainer

/** Runs V418 against rows with and without the date pin and an end time (#8012). */
class PinEndTimeMigrationTest {
    @Test
    fun `a row with the date pin and an end time gets the end time pin beside it`() {
        PostgreSQLContainer(POSTGRES_TEST_IMAGE).use { postgres ->
            postgres.start()
            flyway(postgres, "417").migrate()
            connect(postgres).use { connection ->
                execute(connection, "INSERT INTO events.venue (name, slug) VALUES ('Venue', 'venue')")
                mapOf(
                    "both" to ("'06:00'" to "{title,eventDate}"),
                    "no-end" to ("NULL" to "{eventDate}"),
                    "no-pin" to ("'06:00'" to "{lineup}")
                ).forEach { (slug, row) ->
                    val (endTime, pins) = row
                    execute(
                        connection,
                        "INSERT INTO events.event (venue_id, title, slug, event_date, end_date, end_time, source_id, pinned_fields) " +
                            "SELECT id, 'Night', '$slug', DATE '2027-01-16', DATE '2027-01-17', $endTime, '$slug', '$pins' FROM events.venue"
                    )
                }

                flyway(postgres, "418").migrate()

                rows(connection, "SELECT slug || ' ' || array_to_string(pinned_fields, ',') FROM events.event ORDER BY slug") {
                    it.getString(1)
                } shouldContainExactly listOf("both title,eventDate,endTime", "no-end eventDate", "no-pin lineup")
            }
        }
    }
}
