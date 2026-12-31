package de.norm.events.promoter

import de.norm.events.POSTGRES_TEST_IMAGE
import de.norm.events.connect
import de.norm.events.flyway
import de.norm.events.rows
import io.kotest.matchers.collections.shouldContainExactly
import org.junit.jupiter.api.Test
import org.testcontainers.postgresql.PostgreSQLContainer

/** Runs V408 against the stored spelling, and against a name changed by hand. */
class RestoreLdoWorldPromoterMigrationTest {
    @Test
    fun `restores the capitals and leaves a name changed by hand`() {
        nameAfterMigrating("Ldo World") shouldContainExactly listOf("ldo-world|LDO World")
        nameAfterMigrating("LDO") shouldContainExactly listOf("ldo-world|LDO")
    }

    private fun nameAfterMigrating(stored: String): List<String> =
        PostgreSQLContainer(POSTGRES_TEST_IMAGE).use { postgres ->
            postgres.start()
            flyway(postgres, "407").migrate()
            connect(postgres).use { connection ->
                connection.createStatement().use { it.execute("INSERT INTO events.promoter (name, slug) VALUES ('$stored', 'ldo-world')") }
                flyway(postgres, "408").migrate()
                rows(connection, "SELECT concat_ws('|', slug, name) FROM events.promoter WHERE slug = 'ldo-world'") { it.getString(1) }
            }
        }
}
