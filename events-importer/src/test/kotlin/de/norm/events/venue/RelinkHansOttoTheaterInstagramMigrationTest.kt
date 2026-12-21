package de.norm.events.venue

import de.norm.events.POSTGRES_TEST_IMAGE
import de.norm.events.connect
import de.norm.events.flyway
import de.norm.events.rows
import io.kotest.matchers.collections.shouldContainExactly
import org.junit.jupiter.api.Test
import org.testcontainers.postgresql.PostgreSQLContainer

/** Runs V383 against the venue with the dead link and another venue, then against a link set by hand since. */
class RelinkHansOttoTheaterInstagramMigrationTest {
    @Test
    fun `it replaces the dead link and no other`() {
        linksAfterMigration("https://www.instagram.com/hansottotheater/") shouldContainExactly
            listOf(
                "hans-otto-theater|https://www.instagram.com/hans_otto_theater_potsdam/",
                "lido|https://www.instagram.com/lidoberlin/"
            )
    }

    @Test
    fun `it keeps a link set by hand since`() {
        linksAfterMigration("https://www.instagram.com/by_hand/") shouldContainExactly
            listOf("hans-otto-theater|https://www.instagram.com/by_hand/", "lido|https://www.instagram.com/lidoberlin/")
    }

    private fun linksAfterMigration(stored: String): List<String> =
        PostgreSQLContainer(POSTGRES_TEST_IMAGE).use { postgres ->
            postgres.start()
            flyway(postgres, "382").migrate()
            connect(postgres).use { connection ->
                connection.createStatement().use {
                    it.execute(
                        "INSERT INTO events.venue (name, slug, instagram_url) VALUES ('Hans Otto Theater', 'hans-otto-theater', '$stored'), " +
                            "('Lido', 'lido', 'https://www.instagram.com/lidoberlin/')"
                    )
                }
                flyway(postgres, "383").migrate()
                rows(connection, "SELECT concat(slug, '|', instagram_url) FROM events.venue ORDER BY slug") { it.getString(1) }
            }
        }
}
