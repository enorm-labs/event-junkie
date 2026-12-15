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

/** Runs V357 against the six planted promoter rows, one renamed by hand, and one with no credit to read. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class RestoreMorePromoterInitialismCapitalsMigrationTest {
    private val postgres = PostgreSQLContainer(POSTGRES_TEST_IMAGE)
    private lateinit var connection: Connection

    @BeforeAll
    fun migrateAndPlant() {
        postgres.start()
        connection = connect(postgres)
        flyway(postgres, "356").migrate()
        connection.createStatement().use { statement ->
            statement.execute("SET search_path TO events")
            statement.execute(
                "INSERT INTO promoter (name, slug) VALUES " +
                    "('Atg Touring', 'atg-touring'), ('Lkc Babelsberg', 'lkc-babelsberg'), ('Musikagent Jms', 'musikagent-jms'), " +
                    "('Ntr Team', 'ntr-team'), ('Hfmn Crew', 'hfmn-crew'), " +
                    "('Mind Enterprises Berlin', 'mind-enterprises'), ('Vk Beats_', 'vk-beats')"
            )
        }
        flyway(postgres, "357").migrate()
    }

    @AfterAll
    fun stop() {
        connection.close()
        postgres.stop()
    }

    @Test
    fun `restores the capitals, and leaves a hand-renamed row and an unnamed row alone`() {
        val rows = rows()
        assertSoftly {
            rows["atg-touring"] shouldBe "ATG Touring"
            rows["lkc-babelsberg"] shouldBe "LKC Babelsberg"
            rows["musikagent-jms"] shouldBe "Musikagent JMS"
            rows["ntr-team"] shouldBe "NTR Team"
            rows["hfmn-crew"] shouldBe "HFMN Crew"
            rows["mind-enterprises"] shouldBe "Mind Enterprises Berlin"
            rows["vk-beats"] shouldBe "Vk Beats_"
        }
    }

    @Test
    fun `each new name is the one the normalizer now gives the venue's credit, under the slug it already has`() {
        CREDITS.forEach { (credit, expected) ->
            val (slug, name) = expected
            val canonical = canonicalPromoterName(credit)
            SlugGenerator.slugify(canonical) shouldBe slug
            canonical shouldBe name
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
                "ATG Touring GmbH" to ("atg-touring" to "ATG Touring"),
                "LKC Babelsberg" to ("lkc-babelsberg" to "LKC Babelsberg"),
                "Musikagent JMS GmbH" to ("musikagent-jms" to "Musikagent JMS"),
                "NTR Team" to ("ntr-team" to "NTR Team"),
                "MIND Enterprises GmbH (WF)" to ("mind-enterprises" to "MIND Enterprises"),
                "HFMN CREW" to ("hfmn-crew" to "HFMN Crew")
            )
    }
}
