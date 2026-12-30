package de.norm.events.promoter

import de.norm.events.POSTGRES_TEST_IMAGE
import de.norm.events.connect
import de.norm.events.flyway
import de.norm.events.rows
import de.norm.events.runMigration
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

/** Runs V402 against a night of each promoter, a night of both, and a follow of each. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class MergeCultureNationNordicPromoterMigrationTest {
    private val postgres = PostgreSQLContainer(POSTGRES_TEST_IMAGE)
    private lateinit var connection: Connection
    private val migration =
        requireNotNull(javaClass.getResource("/db/migration/V402__merge_culture_nation_nordic_promoters.sql")).readText()

    @BeforeAll
    fun migrateAndPlant() {
        postgres.start()
        flyway(postgres, "401").migrate()
        connection = connect(postgres)
        connection.createStatement().use { statement ->
            statement.execute("SET search_path TO events")
            statement.execute("INSERT INTO venue (name, slug) VALUES ('Fixture', 'fixture')")
            statement.execute(
                "INSERT INTO promoter (name, slug) VALUES ('Culture Nation Nordic', '$SURVIVOR'), " +
                    "('Culture Nation Nordic Kungsgårdsvägen 11A 39237 Kalmar Schweden', '$LOSER')"
            )
            LINKS.entries.forEachIndexed { index, (sourceId, slugs) ->
                statement.execute(
                    "INSERT INTO event (venue_id, title, slug, event_date, source_id) " +
                        "SELECT id, 'Night', 'night-$index', DATE '2027-04-30', '$sourceId' FROM venue"
                )
                slugs.forEach { slug ->
                    statement.execute(
                        "INSERT INTO event_promoter (event_id, promoter_id) SELECT e.id, p.id FROM event e, promoter p " +
                            "WHERE e.source_id = '$sourceId' AND p.slug = '$slug'"
                    )
                }
            }
            statement.execute(
                "INSERT INTO accounts.account (id, email, locale) VALUES ('$FIRST', 'one@example.de', 'de'), ('$SECOND', 'two@example.de', 'de')"
            )
            // The first account follows the loser only; the second follows both.
            statement.execute(
                "INSERT INTO accounts.follow (account_id, kind, entity_id) " +
                    "SELECT '$FIRST'::uuid, 'promoter', id FROM promoter WHERE slug = '$LOSER' " +
                    "UNION ALL SELECT '$SECOND'::uuid, 'promoter', id FROM promoter WHERE slug IN ('$LOSER', '$SURVIVOR')"
            )
        }
        flyway(postgres, "402").migrate()
    }

    @AfterAll
    fun stop() {
        connection.close()
        postgres.stop()
    }

    @Test
    fun `every night is linked to the survivor once`() {
        LINKS.keys.forEach { sourceId -> promoters(sourceId) shouldContainExactly listOf(SURVIVOR) }
    }

    @Test
    fun `the loser is gone and the survivor keeps its name and slug`() {
        promoterRows() shouldContainExactly listOf("$SURVIVOR|Culture Nation Nordic")
        SlugGenerator.slugify("Culture Nation Nordic") shouldBe SURVIVOR
    }

    @Test
    fun `each account follows the survivor once`() {
        follows() shouldContainExactlyInAnyOrder listOf("$FIRST|$SURVIVOR", "$SECOND|$SURVIVOR")
    }

    @Test
    fun `a run without the loser changes nothing`() {
        val before = Triple(promoterRows(), LINKS.keys.map(::promoters), follows())
        runMigration(connection, migration)
        Triple(promoterRows(), LINKS.keys.map(::promoters), follows()) shouldBe before
    }

    private fun promoterRows(): List<String> = rows(connection, "SELECT concat_ws('|', slug, name) FROM events.promoter ORDER BY slug") { it.getString(1) }

    private fun follows(): List<String> =
        rows(
            connection,
            "SELECT concat_ws('|', f.account_id, p.slug) FROM accounts.follow f JOIN events.promoter p ON p.id = f.entity_id " +
                "WHERE f.kind = 'promoter' ORDER BY 1"
        ) { it.getString(1) }

    private fun promoters(sourceId: String): List<String> =
        rows(
            connection,
            "SELECT p.slug FROM events.event_promoter ep JOIN events.promoter p ON p.id = ep.promoter_id " +
                "JOIN events.event e ON e.id = ep.event_id WHERE e.source_id = '$sourceId' ORDER BY p.slug"
        ) { it.getString(1) }

    private companion object {
        const val SURVIVOR = "culture-nation-nordic"
        const val LOSER = "culture-nation-nordic-kungsgardsvagen-11a-39237-kalmar-schweden"
        const val FIRST = "00000000-0000-0000-0000-000000000001"
        const val SECOND = "00000000-0000-0000-0000-000000000002"
        val LINKS =
            mapOf(
                "admiralspalast:loser-only" to listOf(LOSER),
                "admiralspalast:both" to listOf(LOSER, SURVIVOR),
                "admiralspalast:survivor-only" to listOf(SURVIVOR)
            )
    }
}
