package de.norm.events.promoter

import de.norm.events.POSTGRES_TEST_IMAGE
import de.norm.events.connect
import de.norm.events.flyway
import de.norm.events.rows
import de.norm.events.slug.SlugGenerator
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.testcontainers.postgresql.PostgreSQLContainer
import java.sql.Connection

/** Runs V400 against a night of each promoter, a night of both, and a follow of each. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class MergeKinderphilharmoniePromoterMigrationTest {
    private val postgres = PostgreSQLContainer(POSTGRES_TEST_IMAGE)
    private lateinit var connection: Connection

    @BeforeAll
    fun migrateAndPlant() {
        postgres.start()
        flyway(postgres, "399").migrate()
        connection = connect(postgres)
        connection.createStatement().use { statement ->
            statement.execute("SET search_path TO events")
            statement.execute("INSERT INTO venue (name, slug) VALUES ('Fixture', 'fixture')")
            statement.execute(
                "INSERT INTO promoter (name, slug) VALUES ('Kinderphilharmonie', 'kinderphilharmonie'), " +
                    "('Kinderphilharmonie Berlin', 'kinderphilharmonie-berlin')"
            )
            LINKS.entries.forEachIndexed { index, (sourceId, slugs) ->
                statement.execute(
                    "INSERT INTO event (venue_id, title, slug, event_date, source_id) " +
                        "SELECT id, 'Night', 'night-$index', DATE '2027-07-05', '$sourceId' FROM venue"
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
            // The first account follows the loser only; the second follows both.
            statement.execute(
                "INSERT INTO accounts.follow (account_id, kind, entity_id) " +
                    "SELECT '00000000-0000-0000-0000-000000000001'::uuid, 'promoter', id FROM promoter WHERE slug = 'kinderphilharmonie-berlin' " +
                    "UNION ALL SELECT '00000000-0000-0000-0000-000000000002'::uuid, 'promoter', id FROM promoter " +
                    "WHERE slug IN ('kinderphilharmonie-berlin', 'kinderphilharmonie')"
            )
        }
        flyway(postgres, "400").migrate()
    }

    @AfterAll
    fun stop() {
        connection.close()
        postgres.stop()
    }

    @Test
    fun `the loser's night is linked to the survivor`() {
        promoters("peter_edel:klassik-fuer-kleine-0-18-monate") shouldContainExactly listOf("kinderphilharmonie")
    }

    @Test
    fun `a night linked to both keeps one link to the survivor`() {
        promoters("peter_edel:klassik-fuer-kleine-both") shouldContainExactly listOf("kinderphilharmonie")
        promoters("peter_edel:klassik-fuer-kleine-3-7-jahre") shouldContainExactly listOf("kinderphilharmonie")
    }

    @Test
    fun `the loser is gone and the survivor keeps its name and slug`() {
        rows(connection, "SELECT concat_ws('|', slug, name) FROM events.promoter") { it.getString(1) } shouldContainExactly
            listOf("kinderphilharmonie|Kinderphilharmonie")
        SlugGenerator.slugify("Kinderphilharmonie") shouldBe "kinderphilharmonie"
    }

    @Test
    fun `each account follows the survivor once`() {
        rows(
            connection,
            "SELECT concat_ws('|', f.account_id, p.slug) FROM accounts.follow f JOIN events.promoter p ON p.id = f.entity_id WHERE f.kind = 'promoter'"
        ) { it.getString(1) } shouldContainExactlyInAnyOrder
            listOf("00000000-0000-0000-0000-000000000001|kinderphilharmonie", "00000000-0000-0000-0000-000000000002|kinderphilharmonie")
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
                "peter_edel:klassik-fuer-kleine-0-18-monate" to listOf("kinderphilharmonie-berlin"),
                "peter_edel:klassik-fuer-kleine-both" to listOf("kinderphilharmonie-berlin", "kinderphilharmonie"),
                "peter_edel:klassik-fuer-kleine-3-7-jahre" to listOf("kinderphilharmonie")
            )
    }
}
