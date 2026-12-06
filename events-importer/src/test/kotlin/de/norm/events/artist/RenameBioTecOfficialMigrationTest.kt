package de.norm.events.artist

import de.norm.events.POSTGRES_TEST_IMAGE
import de.norm.events.connect
import de.norm.events.flyway
import de.norm.events.rows
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.stripArtistSuffix
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.testcontainers.postgresql.PostgreSQLContainer
import java.sql.Connection

/**
 * Runs V324 against Der Weisse Hase's `BioTec -official` of the night of 2026-12-05, then again where the row is absent
 * and where another source bills it too.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class RenameBioTecOfficialMigrationTest {
    private val postgres = PostgreSQLContainer(POSTGRES_TEST_IMAGE)
    private lateinit var connection: Connection

    @BeforeAll
    fun migrateAndPlant() {
        postgres.start()
        flyway(postgres, "321").migrate()
        connection = connect(postgres)
        connection.createStatement().use { statement ->
            statement.execute("SET search_path TO events")
            statement.execute("INSERT INTO venue (name, slug) VALUES ('Fixture', 'fixture')")
            EVENTS.forEachIndexed { index, sourceId ->
                statement.execute(
                    "INSERT INTO event (venue_id, title, slug, event_date, source_id) " +
                        "SELECT id, 'Night', 'night-$index', DATE '2026-12-05', '$sourceId' FROM venue"
                )
            }
            statement.execute("INSERT INTO artist (name, slug) VALUES ('Der Eggert', 'der-eggert')")
            statement.execute("INSERT INTO accounts.account (id, email, locale) VALUES ('$ACCOUNT', 'one@example.de', 'de')")
        }
        plant()
        bill("der-eggert", HOLE_NIGHT, 0)
        bill(MARKED_NAME, HOLE_NIGHT, 1)
        connection.createStatement().use {
            it.execute(
                "INSERT INTO accounts.follow (account_id, kind, entity_id) " +
                    "SELECT '$ACCOUNT'::uuid, 'artist', id FROM events.artist WHERE slug = '$MARKED_NAME'"
            )
        }
        flyway(postgres, "324").migrate()
    }

    @AfterAll
    fun stop() {
        connection.close()
        postgres.stop()
    }

    @Test
    fun `the night bills BioTec in the marked row's place, and the marked row goes`() {
        lineup(HOLE_NIGHT) shouldContainExactly listOf("der-eggert|0|f", "biotec|1|f")
        artistSlugs(MARKED_NAME).shouldBeEmpty()
        rows(connection, "SELECT name FROM events.artist WHERE slug = 'biotec'") { it.getString(1) } shouldContainExactly listOf("BioTec")
    }

    @Test
    fun `the prefix is the source's and the new slug is the one an import resolves the billed name to`() {
        EventSource.DER_WEISSE_HASE.sourceIdPrefix shouldBe "der_weisse_hase:"
        artistSlugFor(stripArtistSuffix("BioTec -official-"), HOLE_NIGHT) shouldBe "biotec"
    }

    @Test
    fun `the follower of the marked row follows BioTec`() {
        rows(
            connection,
            "SELECT a.slug FROM accounts.follow f JOIN events.artist a ON a.id = f.entity_id WHERE f.kind = 'artist'"
        ) { it.getString(1) } shouldContainExactly listOf("biotec")
    }

    @Test
    fun `a row another source bills too stays with that billing`() {
        plant()
        bill(MARKED_NAME, OTHER_SOURCE_NIGHT, 5)
        try {
            rerun()
            artistSlugs(MARKED_NAME) shouldContainExactly listOf(MARKED_NAME)
            lineup(OTHER_SOURCE_NIGHT) shouldContainExactly listOf("$MARKED_NAME|5|t")
        } finally {
            connection.createStatement().use { it.execute("DELETE FROM events.artist WHERE slug = '$MARKED_NAME'") }
        }
    }

    @Test
    fun `it changes nothing where the row is absent, and a second run changes nothing`() {
        val before = snapshot()
        rerun()
        rerun()
        snapshot() shouldContainExactly before
    }

    private fun plant() {
        connection.createStatement().use {
            it.execute("INSERT INTO events.artist (name, slug) VALUES ('BioTec -official', '$MARKED_NAME')")
        }
    }

    private fun bill(
        artistSlug: String,
        sourceId: String,
        order: Int
    ) {
        connection.createStatement().use {
            it.execute(
                "INSERT INTO events.event_artist (event_id, artist_id, billing_order, title_derived) " +
                    "SELECT e.id, a.id, $order, ${sourceId == OTHER_SOURCE_NIGHT} FROM events.event e, events.artist a " +
                    "WHERE e.source_id = '$sourceId' AND a.slug = '$artistSlug'"
            )
        }
    }

    /** The migration's statements again in one transaction, as Flyway runs them: its temporary tables drop on commit. */
    private fun rerun() {
        connection.autoCommit = false
        try {
            connection.createStatement().use { statement ->
                statement.execute("SET LOCAL search_path TO events")
                statement.execute(requireNotNull(javaClass.getResource("/db/migration/V324__rename_der_weisse_hase_biotec_official.sql")).readText())
            }
            connection.commit()
        } finally {
            connection.autoCommit = true
        }
    }

    private fun artistSlugs(vararg slugs: String): List<String> =
        rows(connection, "SELECT slug FROM events.artist WHERE slug IN (${slugs.joinToString { "'$it'" }}) ORDER BY slug") { it.getString(1) }

    private fun lineup(sourceId: String): List<String> =
        rows(
            connection,
            "SELECT concat_ws('|', a.slug, ea.billing_order, ea.title_derived) FROM events.event_artist ea JOIN events.artist a ON a.id = ea.artist_id " +
                "JOIN events.event e ON e.id = ea.event_id WHERE e.source_id = '$sourceId' ORDER BY ea.billing_order, a.slug"
        ) { it.getString(1) }

    /** Every artist, link and follow, as text. */
    private fun snapshot(): List<String> =
        rows(
            connection,
            "SELECT line FROM (SELECT 'artist ' || a::text AS line FROM events.artist a " +
                "UNION ALL SELECT 'link ' || ea::text FROM events.event_artist ea " +
                "UNION ALL SELECT 'follow ' || f::text FROM accounts.follow f) all_rows ORDER BY line"
        ) { it.getString(1) }

    private companion object {
        const val MARKED_NAME = "biotec-official"
        const val HOLE_NIGHT = "der_weisse_hase:2026-12-05-hole"
        const val OTHER_SOURCE_NIGHT = "fitzroy:2026-12-05-night"
        const val ACCOUNT = "00000000-0000-0000-0000-000000000001"
        val EVENTS = listOf(HOLE_NIGHT, OTHER_SOURCE_NIGHT)
    }
}
