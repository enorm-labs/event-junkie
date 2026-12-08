package de.norm.events.artist

import de.norm.events.POSTGRES_TEST_IMAGE
import de.norm.events.connect
import de.norm.events.flyway
import de.norm.events.rows
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.testcontainers.postgresql.PostgreSQLContainer
import java.sql.Connection

/** Runs V333 against a decomposed name, a composed one, and a decomposed homonym of a composed row (#6175). */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ComposeArtistNamesToNfcMigrationTest {
    private val postgres = PostgreSQLContainer(POSTGRES_TEST_IMAGE)
    private lateinit var connection: Connection

    @BeforeAll
    fun migrateAndPlant() {
        postgres.start()
        flyway(postgres, "332").migrate()
        connection = connect(postgres)
        connection.prepareStatement("INSERT INTO events.artist (name, slug, name_changed_at) VALUES (?, ?, TIMESTAMPTZ '$NAMED_AT')").use { insert ->
            PLANTED.forEach { (slug, name) ->
                insert.setString(1, name)
                insert.setString(2, slug)
                insert.executeUpdate()
            }
        }
        flyway(postgres, "333").migrate()
    }

    @AfterAll
    fun stop() {
        connection.close()
        postgres.stop()
    }

    @Test
    fun `a decomposed name is composed and keeps its slug`() {
        nameOf("nuria") shouldBe "Núria"
    }

    @Test
    fun `a composed name is unchanged`() {
        nameOf("zoe") shouldBe "Zoë"
    }

    @Test
    fun `a decomposed homonym of a composed row is composed and stays a row of its own`() {
        rows(connection, "SELECT slug || '|' || name FROM events.artist WHERE slug LIKE 'moller%' ORDER BY slug") { it.getString(1) } shouldContainExactly
            listOf("moller|Möller", "moller-2|Möller")
    }

    @Test
    fun `the composition keeps when each name last changed`() {
        rows(connection, "SELECT count(*) FROM events.artist WHERE name_changed_at <> TIMESTAMPTZ '$NAMED_AT'") { it.getInt(1) }.single() shouldBe 0
    }

    @Test
    fun `the rename trigger is on again`() {
        rows(connection, "SELECT tgenabled FROM pg_trigger WHERE tgname = 'trg_artist_name_changed_at'") { it.getString(1) }.single() shouldBe "O"
    }

    private fun nameOf(slug: String): String = rows(connection, "SELECT name FROM events.artist WHERE slug = '$slug'") { it.getString(1) }.single()

    private companion object {
        const val NAMED_AT = "2026-01-01 00:00:00+00"

        val PLANTED =
            listOf(
                "nuria" to "Núria",
                "zoe" to "Zoë",
                "moller" to "Möller",
                "moller-2" to "Möller"
            )
    }
}
