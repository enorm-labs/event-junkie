package de.norm.events.venue

import de.norm.events.POSTGRES_TEST_IMAGE
import de.norm.events.connect
import de.norm.events.flyway
import de.norm.events.rows
import io.kotest.matchers.collections.shouldContainExactly
import org.junit.jupiter.api.Test
import org.testcontainers.postgresql.PostgreSQLContainer

/** Runs V375, V376 and V378 against a venue without a capacity, one an operator has set since, and one no file names. */
class SetVenueCapacityMigrationTest {
    @Test
    fun `it fills an empty capacity and keeps one already set`() {
        PostgreSQLContainer(POSTGRES_TEST_IMAGE).use { postgres ->
            postgres.start()
            flyway(postgres, "373").migrate()
            connect(postgres).use { connection ->
                connection.createStatement().use {
                    it.execute(
                        "INSERT INTO events.venue (name, slug, capacity) VALUES " +
                            "('Lido', 'lido', NULL), ('WABE', 'wabe', NULL), ('ROSA', 'rosa', NULL), ('Zitadelle', 'zitadelle', NULL), ('Prachtwerk', 'prachtwerk', 180), ('Fixture', 'fixture', NULL)"
                    )
                }
                flyway(postgres, "378").migrate()

                rows(connection, "SELECT concat(slug, '|', capacity) FROM events.venue ORDER BY slug") { it.getString(1) } shouldContainExactly
                    listOf("fixture|", "lido|600", "prachtwerk|180", "rosa|1200", "wabe|400", "zitadelle|10000")
            }
        }
    }
}
