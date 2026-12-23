package de.norm.events.artist

import de.norm.events.POSTGRES_TEST_IMAGE
import de.norm.events.connect
import de.norm.events.execute
import de.norm.events.flyway
import de.norm.events.rows
import de.norm.events.runMigration
import de.norm.events.scraper.EventSource
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.testcontainers.postgresql.PostgreSQLContainer
import java.sql.Connection

/** Runs V388 against the three venues that billed `spy` on production, a hand-renamed row, and an empty database. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class SplitSpyPerVenueMigrationTest {
    private val postgres = PostgreSQLContainer(POSTGRES_TEST_IMAGE)
    private lateinit var connection: Connection
    private val migration = requireNotNull(javaClass.getResource("/db/migration/V388__split_spy_per_venue.sql")).readText()

    @BeforeAll
    fun migrate() {
        postgres.start()
        flyway(postgres, "387").migrate()
        connection = connect(postgres)
        execute("INSERT INTO events.venue (name, slug) VALUES ('Fixture', 'fixture')")
    }

    @BeforeEach
    fun clear() {
        execute("DELETE FROM events.event")
        execute("DELETE FROM events.artist")
    }

    @AfterAll
    fun stop() {
        connection.close()
        postgres.stop()
    }

    @Test
    fun `Schokoladen and Neue Zukunft move to rows of their own, and Duncker's DJ keeps spy`() {
        storeAsProduction("SPY")

        run()

        billed(DUNCKER) shouldContainExactly listOf("spy")
        billed(SCHOKOLADEN) shouldContainExactly listOf("spy-2")
        billed(NEUE_ZUKUNFT) shouldContainExactly listOf("spy-3", "combust")
        artists() shouldContainExactly listOf("combust|Combust", "spy|SPY", "spy-2|Spy", "spy-3|SPY")
    }

    @Test
    fun `a row renamed to Spy by hand is split the same way`() {
        storeAsProduction("Spy")

        run()

        billed(SCHOKOLADEN) shouldContainExactly listOf("spy-2")
        billed(NEUE_ZUKUNFT) shouldContainExactly listOf("spy-3", "combust")
    }

    @Test
    fun `a row renamed to another act is left alone`() {
        storeAsProduction("Spy Kids")

        run()

        billed(SCHOKOLADEN) shouldContainExactly listOf("spy")
        artists() shouldContainExactly listOf("combust|Combust", "spy|Spy Kids")
    }

    @Test
    fun `it changes nothing in a database without the row`() {
        run()

        artists().shouldBeEmpty()
    }

    @Test
    fun `a second run changes nothing`() {
        storeAsProduction("SPY")
        run()
        val before = snapshot()

        run()

        snapshot() shouldContainExactly before
    }

    @Test
    fun `the source prefixes are the ones the importer writes`() {
        listOf(EventSource.SCHOKOLADEN, EventSource.NEUE_ZUKUNFT).forEach { migration shouldContain "'${it.sourceIdPrefix}'" }
    }

    /** Row 360 and its three venues as production stored them on 2026-12-23, with Combust beside SPY. */
    private fun storeAsProduction(name: String) {
        artist("spy", name)
        artist("combust", "Combust")
        listOf(DUNCKER, SCHOKOLADEN, NEUE_ZUKUNFT).forEach {
            night(it)
            bill("spy", it, 0)
        }
        bill("combust", NEUE_ZUKUNFT, 1)
    }

    private fun night(sourceId: String) =
        execute(
            "INSERT INTO events.event (venue_id, title, slug, event_date, source_id) " +
                "SELECT id, 'Night', md5('$sourceId'), DATE '2026-12-24', '$sourceId' FROM events.venue"
        )

    private fun artist(
        slug: String,
        name: String
    ) = execute("INSERT INTO events.artist (name, slug) VALUES ('$name', '$slug')")

    private fun bill(
        artistSlug: String,
        sourceId: String,
        order: Int
    ) = execute(
        "INSERT INTO events.event_artist (event_id, artist_id, billing_order, role) " +
            "SELECT e.id, a.id, $order, 'HEADLINER' FROM events.event e, events.artist a " +
            "WHERE e.source_id = '$sourceId' AND a.slug = '$artistSlug'"
    )

    private fun execute(sql: String) = execute(connection, sql)

    private fun run() = runMigration(connection, migration)

    private fun billed(sourceId: String): List<String> =
        rows(
            connection,
            "SELECT a.slug FROM events.event_artist ea JOIN events.artist a ON a.id = ea.artist_id " +
                "JOIN events.event e ON e.id = ea.event_id WHERE e.source_id = '$sourceId' ORDER BY ea.billing_order"
        ) { it.getString(1) }

    private fun artists(): List<String> = rows(connection, "SELECT slug || '|' || name FROM events.artist ORDER BY slug") { it.getString(1) }

    /** Every artist and link, as text. */
    private fun snapshot(): List<String> =
        rows(
            connection,
            "SELECT line FROM (SELECT 'artist ' || a::text AS line FROM events.artist a " +
                "UNION ALL SELECT 'link ' || ea::text FROM events.event_artist ea) all_rows ORDER BY line"
        ) { it.getString(1) }

    private companion object {
        const val DUNCKER = "duncker:1903161600687863"
        const val SCHOKOLADEN = "schokoladen:e20270115"
        const val NEUE_ZUKUNFT = "neue_zukunft:0292de53-cc1a-4fc7-ad12-835cdd8b823c"
    }
}
