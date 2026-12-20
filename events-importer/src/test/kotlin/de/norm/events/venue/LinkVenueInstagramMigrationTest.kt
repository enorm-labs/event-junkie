package de.norm.events.venue

import de.norm.events.POSTGRES_TEST_IMAGE
import de.norm.events.connect
import de.norm.events.flyway
import de.norm.events.rows
import io.kotest.matchers.collections.shouldContainExactly
import org.junit.jupiter.api.Test
import org.testcontainers.postgresql.PostgreSQLContainer

/** Runs V377 against a venue without a link, one an operator has linked since, and one the file does not name. */
class LinkVenueInstagramMigrationTest {
    @Test
    fun `it links a venue without an account, keeps a link already set and puts no venue on the drafts list`() {
        PostgreSQLContainer(POSTGRES_TEST_IMAGE).use { postgres ->
            postgres.start()
            flyway(postgres, "376").migrate()
            connect(postgres).use { connection ->
                val listed = { rows(connection, "SELECT count(*) FROM events.instagram_venue") { it.getInt(1) } }
                connection.createStatement().use {
                    it.execute(
                        "INSERT INTO events.venue (name, slug, instagram_url) VALUES ('Slaughterhouse', 'slaughterhouse', NULL), " +
                            "('Pirschheide', 'pirschheide', 'https://www.instagram.com/by_hand/'), ('Fixture', 'fixture', NULL)"
                    )
                }
                val before = listed()
                flyway(postgres, "377").migrate()

                rows(connection, "SELECT concat(slug, '|', instagram_url) FROM events.venue ORDER BY slug") { it.getString(1) } shouldContainExactly
                    listOf(
                        "fixture|",
                        "pirschheide|https://www.instagram.com/by_hand/",
                        "slaughterhouse|https://www.instagram.com/slaughterhouse_berlin/"
                    )
                listed() shouldContainExactly before
            }
        }
    }
}
