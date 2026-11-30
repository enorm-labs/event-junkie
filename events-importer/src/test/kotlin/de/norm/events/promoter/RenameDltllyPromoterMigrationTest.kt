package de.norm.events.promoter

import de.norm.events.POSTGRES_TEST_IMAGE
import de.norm.events.connect
import de.norm.events.flyway
import de.norm.events.rows
import de.norm.events.slug.SlugGenerator
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.testcontainers.postgresql.PostgreSQLContainer
import java.sql.Connection

/** Runs V300 against the stored Festsaal presenter with a night and a follow, and no survivor row. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class RenameDltllyPromoterMigrationTest {
    private val postgres = PostgreSQLContainer(POSTGRES_TEST_IMAGE)
    private lateinit var connection: Connection
    private var plantedId = 0L

    @BeforeAll
    fun migrateAndPlant() {
        postgres.start()
        flyway(postgres, "299").migrate()
        connection = connect(postgres)
        connection.createStatement().use { statement ->
            statement.execute("SET search_path TO events")
            statement.execute("INSERT INTO venue (name, slug) VALUES ('Fixture', 'fixture')")
            statement.execute("INSERT INTO promoter (name, slug) VALUES ('Dont Let The Label You', 'dont-let-the-label-you')")
            statement.execute(
                "INSERT INTO event (venue_id, title, slug, event_date, source_id) " +
                    "SELECT id, 'DLTLLY', 'dltlly', DATE '2026-12-05', '$SOURCE_ID' FROM venue"
            )
            statement.execute(
                "INSERT INTO event_promoter (event_id, promoter_id) SELECT e.id, p.id FROM event e, promoter p " +
                    "WHERE e.source_id = '$SOURCE_ID' AND p.slug = 'dont-let-the-label-you'"
            )
            statement.execute("INSERT INTO accounts.account (id, email, locale) VALUES ('$ACCOUNT', 'one@example.de', 'de')")
            statement.execute(
                "INSERT INTO accounts.follow (account_id, kind, entity_id) " +
                    "SELECT '$ACCOUNT'::uuid, 'promoter', id FROM promoter WHERE slug = 'dont-let-the-label-you'"
            )
        }
        plantedId = rows(connection, "SELECT id FROM events.promoter") { it.getLong(1) }.single()
        flyway(postgres, "300").migrate()
    }

    @AfterAll
    fun stop() {
        connection.close()
        postgres.stop()
    }

    @Test
    fun `the row is renamed in place to the league's name`() {
        rows(connection, "SELECT concat_ws('|', id, slug, name) FROM events.promoter") { it.getString(1) } shouldContainExactly
            listOf("$plantedId|don-t-let-the-label-label-you|Don't Let The Label Label You!")
    }

    @Test
    fun `the night and the follow stay on the row`() {
        rows(
            connection,
            "SELECT p.slug FROM events.event_promoter ep JOIN events.promoter p ON p.id = ep.promoter_id " +
                "JOIN events.event e ON e.id = ep.event_id WHERE e.source_id = '$SOURCE_ID'"
        ) { it.getString(1) } shouldContainExactly listOf("don-t-let-the-label-label-you")
        rows(connection, "SELECT entity_id FROM accounts.follow WHERE kind = 'promoter'") { it.getLong(1) } shouldContainExactly listOf(plantedId)
    }

    @Test
    fun `the migration's survivor is the slug the import derives for Festsaal's credit`() {
        SlugGenerator.slugify(canonicalPromoterName("Dont Let The Label You")) shouldBe "don-t-let-the-label-label-you"
    }

    private companion object {
        const val SOURCE_ID = "festsaal:dltlly-dissember-x"
        const val ACCOUNT = "00000000-0000-0000-0000-000000000001"
    }
}
