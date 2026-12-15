package de.norm.events.promoter

import de.norm.events.POSTGRES_TEST_IMAGE
import de.norm.events.connect
import de.norm.events.flyway
import de.norm.events.slug.SlugGenerator
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.testcontainers.postgresql.PostgreSQLContainer
import java.sql.Connection

/** Runs V356 against the four planted promoter rows and a row it does not name. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class RestorePromoterInitialismCapitalsMigrationTest {
    private val postgres = PostgreSQLContainer(POSTGRES_TEST_IMAGE)
    private lateinit var connection: Connection

    @BeforeAll
    fun migrateAndPlant() {
        postgres.start()
        connection = connect(postgres)
        flyway(postgres, "355").migrate()
        connection.createStatement().use { statement ->
            statement.execute("SET search_path TO events")
            statement.execute(
                "INSERT INTO promoter (name, slug) VALUES " +
                    "('Hc Hainich', 'hc-hainich'), ('Lc Live-Concerts', 'lc-live-concerts'), ('Mlb Mango', 'mlb-mango'), " +
                    "('Wwf Ludwigsfelde', 'wwf-ludwigsfelde'), ('Atg Touring', 'atg-touring')"
            )
        }
        flyway(postgres, "356").migrate()
    }

    @AfterAll
    fun stop() {
        connection.close()
        postgres.stop()
    }

    @Test
    fun `restores the capitals of the four rows, and leaves a row it does not name alone`() {
        val rows = rows()
        assertSoftly {
            rows["hc-hainich"] shouldBe "HC Hainich"
            rows["lc-live-concerts"] shouldBe "LC Live-Concerts"
            rows["mlb-mango"] shouldBe "MLB Mango"
            rows["wwf-ludwigsfelde"] shouldBe "WWF Ludwigsfelde"
            rows["atg-touring"] shouldBe "Atg Touring"
        }
    }

    @Test
    fun `each stored name is the one the normalizer now gives the credit, under the slug it already has`() {
        val rows = rows()
        CREDITS.forEach { (credit, slug) ->
            val canonical = canonicalPromoterName(credit)
            SlugGenerator.slugify(canonical) shouldBe slug
            canonical shouldBe rows[slug]
        }
    }

    private fun rows(): Map<String, String> =
        connection.createStatement().use { statement ->
            statement.executeQuery("SELECT slug, name FROM events.promoter").use { rs ->
                generateSequence { if (rs.next()) rs.getString(1) to rs.getString(2) else null }.toMap()
            }
        }

    private companion object {
        val CREDITS =
            mapOf(
                "HC Hainich Concerts GmbH" to "hc-hainich",
                "LC Live-Concerts" to "lc-live-concerts",
                "MLB Mango" to "mlb-mango",
                "WWF Ludwigsfelde e.V." to "wwf-ludwigsfelde"
            )
    }
}
