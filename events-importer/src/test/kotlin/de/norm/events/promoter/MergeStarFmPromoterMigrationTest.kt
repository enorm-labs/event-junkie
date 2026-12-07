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

/** Runs V329 against a night of each promoter, a night of both, and a follow of each (#5670). */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class MergeStarFmPromoterMigrationTest {
    private val postgres = PostgreSQLContainer(POSTGRES_TEST_IMAGE)
    private lateinit var connection: Connection
    private var reviewedId = 0L

    @BeforeAll
    fun migrateAndPlant() {
        postgres.start()
        flyway(postgres, "328").migrate()
        connection = connect(postgres)
        connection.createStatement().use { statement ->
            statement.execute("SET search_path TO events")
            statement.execute("INSERT INTO venue (name, slug) VALUES ('Fixture', 'fixture')")
            statement.execute(
                "INSERT INTO promoter (name, slug, kind, reviewed_at) VALUES ('StarFm', 'starfm', 'media', now()), ('Star FM', 'star-fm', NULL, NULL)"
            )
            LINKS.entries.forEachIndexed { index, (sourceId, slugs) ->
                statement.execute(
                    "INSERT INTO event (venue_id, title, slug, event_date, source_id) " +
                        "SELECT id, 'Night', 'night-$index', DATE '2027-03-01', '$sourceId' FROM venue"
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
                    "SELECT '00000000-0000-0000-0000-000000000001'::uuid, 'promoter', id FROM promoter WHERE slug = 'star-fm' " +
                    "UNION ALL SELECT '00000000-0000-0000-0000-000000000002'::uuid, 'promoter', id FROM promoter " +
                    "WHERE slug IN ('star-fm', 'starfm')"
            )
        }
        reviewedId = rows(connection, "SELECT id FROM events.promoter WHERE slug = 'starfm'") { it.getLong(1) }.single()
        flyway(postgres, "329").migrate()
    }

    @AfterAll
    fun stop() {
        connection.close()
        postgres.stop()
    }

    @Test
    fun `every night credits the merged row once`() {
        LINKS.keys.forEach { promoters(it) shouldContainExactly listOf("star-fm") }
    }

    @Test
    fun `the reviewed row survives under the normalizer's slug and name`() {
        rows(connection, "SELECT concat_ws('|', id, slug, name, kind, reviewed_at IS NOT NULL) FROM events.promoter") {
            it.getString(1)
        } shouldContainExactly listOf("$reviewedId|star-fm|Star FM|media|t")
        // Frannz Club writes "StarFm", Columbia Theater "Star FM"; the next import lands on the survivor.
        listOf("StarFm", "Star FM", "STAR FM").forEach { canonicalPromoterName(it) shouldBe "Star FM" }
        SlugGenerator.slugify("Star FM") shouldBe "star-fm"
    }

    @Test
    fun `each account follows the survivor once`() {
        rows(
            connection,
            "SELECT concat_ws('|', f.account_id, p.slug) FROM accounts.follow f JOIN events.promoter p ON p.id = f.entity_id WHERE f.kind = 'promoter'"
        ) { it.getString(1) } shouldContainExactlyInAnyOrder
            listOf("00000000-0000-0000-0000-000000000001|star-fm", "00000000-0000-0000-0000-000000000002|star-fm")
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
                "columbia_theater:2027-03-01-loser" to listOf("star-fm"),
                "frannz_club:2027-03-02-both" to listOf("star-fm", "starfm"),
                "frannz_club:2027-03-03-survivor" to listOf("starfm")
            )
    }
}
