package de.norm.events.artist

import de.norm.events.POSTGRES_TEST_IMAGE
import de.norm.events.connect
import de.norm.events.flyway
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.testcontainers.postgresql.PostgreSQLContainer
import java.sql.Connection

/** Runs V343 against planted artist rows on a database migrated to before it. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class RestoreAbfCapitalsMigrationTest {
    private val postgres = PostgreSQLContainer(POSTGRES_TEST_IMAGE)
    private lateinit var connection: Connection

    @BeforeAll
    fun migrateAndPlant() {
        postgres.start()
        connection = connect(postgres)
        flyway(postgres, "342").migrate()
        connection.createStatement().use { statement ->
            statement.execute("SET search_path TO events")
            statement.execute("INSERT INTO artist (name, slug) VALUES ('Abf', 'abf')")
            statement.execute("INSERT INTO artist (name, slug) VALUES ('ABF Brothers', 'abf-brothers')")
        }
        flyway(postgres, "343").migrate()
    }

    @AfterAll
    fun stop() {
        connection.close()
        postgres.stop()
    }

    @Test
    fun `restores the capitals of abf and pins it, and leaves ABF Brothers alone`() {
        val rows = rows()
        assertSoftly {
            rows["abf"] shouldBe ("ABF" to true)
            rows["abf-brothers"] shouldBe ("ABF Brothers" to false)
        }
    }

    @Test
    fun `the stored name is the one the normalizer now gives the billing, under the slug it already has`() {
        canonicalArtistName("ABF") shouldBe rows().getValue("abf").first
        artistSlugFor("ABF") shouldBe "abf"
    }

    private fun rows(): Map<String, Pair<String, Boolean>> =
        connection.createStatement().use { statement ->
            statement.executeQuery("SELECT slug, name, name_pinned FROM events.artist").use { rs ->
                generateSequence { if (rs.next()) rs.getString(1) to (rs.getString(2) to rs.getBoolean(3)) else null }.toMap()
            }
        }
}
