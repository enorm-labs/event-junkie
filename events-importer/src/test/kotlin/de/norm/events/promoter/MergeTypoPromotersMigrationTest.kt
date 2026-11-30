package de.norm.events.promoter

import de.norm.events.POSTGRES_TEST_IMAGE
import de.norm.events.connect
import de.norm.events.flyway
import de.norm.events.rows
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.testcontainers.postgresql.PostgreSQLContainer
import java.sql.Connection

/** Runs V301 against a night of each loser, a night of a loser and its survivor, and a follow of each. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class MergeTypoPromotersMigrationTest {
    private val postgres = PostgreSQLContainer(POSTGRES_TEST_IMAGE)
    private lateinit var connection: Connection

    @BeforeAll
    fun migrateAndPlant() {
        postgres.start()
        flyway(postgres, "300").migrate()
        connection = connect(postgres)
        connection.createStatement().use { statement ->
            statement.execute("SET search_path TO events")
            statement.execute("INSERT INTO venue (name, slug) VALUES ('Fixture', 'fixture')")
            statement.execute(
                "INSERT INTO promoter (name, slug) VALUES ('All Rooms', 'all-rooms'), ('All Roooms', 'all-roooms'), " +
                    "('punkfilmfest berlin', 'punkfilmfest-berlin'), ('punkfilmfest', 'punkfilmfest'), " +
                    "('Kiezpoeten', 'kiezpoeten'), ('Kiezpoeten Habert, Bader-Iskraut, Völk', 'kiezpoeten-habert-bader-iskraut-volk')"
            )
            LINKS.entries.forEachIndexed { index, (sourceId, slugs) ->
                statement.execute(
                    "INSERT INTO event (venue_id, title, slug, event_date, source_id) " +
                        "SELECT id, 'Night', 'night-$index', DATE '2027-10-22', '$sourceId' FROM venue"
                )
                slugs.forEach { slug ->
                    statement.execute(
                        "INSERT INTO event_promoter (event_id, promoter_id) SELECT e.id, p.id FROM event e, promoter p " +
                            "WHERE e.source_id = '$sourceId' AND p.slug = '$slug'"
                    )
                }
            }
            statement.execute(
                "INSERT INTO accounts.account (id, email, locale) VALUES " +
                    "('00000000-0000-0000-0000-000000000001', 'one@example.de', 'de'), " +
                    "('00000000-0000-0000-0000-000000000002', 'two@example.de', 'de')"
            )
            // The first account follows a loser only; the second follows a loser and its survivor.
            statement.execute(
                "INSERT INTO accounts.follow (account_id, kind, entity_id) " +
                    "SELECT '00000000-0000-0000-0000-000000000001'::uuid, 'promoter', id FROM promoter WHERE slug = 'all-roooms' " +
                    "UNION ALL SELECT '00000000-0000-0000-0000-000000000002'::uuid, 'promoter', id FROM promoter " +
                    "WHERE slug IN ('kiezpoeten-habert-bader-iskraut-volk', 'kiezpoeten')"
            )
        }
        flyway(postgres, "301").migrate()
    }

    @AfterAll
    fun stop() {
        connection.close()
        postgres.stop()
    }

    @Test
    fun `each loser's night is linked to its survivor`() {
        promoters("insel:edb") shouldContainExactly listOf("all-rooms")
        promoters("schokoladen:pornobalken") shouldContainExactly listOf("punkfilmfest-berlin")
        promoters("admiralspalast:slam") shouldContainExactly listOf("kiezpoeten")
    }

    @Test
    fun `a night linked to a loser and its survivor keeps one link to the survivor`() {
        promoters("schokoladen:both") shouldContainExactly listOf("punkfilmfest-berlin")
    }

    @Test
    fun `the losers are gone and the survivors keep their names`() {
        rows(connection, "SELECT concat_ws('|', slug, name) FROM events.promoter ORDER BY slug") { it.getString(1) } shouldContainExactly
            listOf("all-rooms|All Rooms", "kiezpoeten|Kiezpoeten", "punkfilmfest-berlin|punkfilmfest berlin")
    }

    @Test
    fun `each account follows the survivor once`() {
        rows(
            connection,
            "SELECT concat_ws('|', f.account_id, p.slug) FROM accounts.follow f JOIN events.promoter p ON p.id = f.entity_id WHERE f.kind = 'promoter'"
        ) { it.getString(1) } shouldContainExactlyInAnyOrder
            listOf("00000000-0000-0000-0000-000000000001|all-rooms", "00000000-0000-0000-0000-000000000002|kiezpoeten")
        rows(connection, "SELECT count(*) FROM accounts.follow") { it.getInt(1) }.single() shouldBe 2
    }

    private fun promoters(sourceId: String): List<String> =
        rows(
            connection,
            "SELECT p.slug FROM events.event_promoter ep JOIN events.promoter p ON p.id = ep.promoter_id " +
                "JOIN events.event e ON e.id = ep.event_id WHERE e.source_id = '$sourceId' ORDER BY p.slug"
        ) { it.getString(1) }

    private companion object {
        val LINKS =
            mapOf(
                "insel:edb" to listOf("all-roooms"),
                "schokoladen:pornobalken" to listOf("punkfilmfest"),
                "schokoladen:both" to listOf("punkfilmfest", "punkfilmfest-berlin"),
                "admiralspalast:slam" to listOf("kiezpoeten-habert-bader-iskraut-volk")
            )
    }
}
