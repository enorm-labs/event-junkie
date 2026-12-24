package de.norm.events.artist

import de.norm.events.POSTGRES_TEST_IMAGE
import de.norm.events.connect
import de.norm.events.execute
import de.norm.events.flyway
import de.norm.events.rows
import de.norm.events.runMigration
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.testcontainers.postgresql.PostgreSQLContainer
import java.sql.Connection

/** Runs V390 against Rough Trade's hand-entered night beside the German band's row, and against a database without the night. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class AddRoughTradeChinchillaMigrationTest {
    private val postgres = PostgreSQLContainer(POSTGRES_TEST_IMAGE)
    private lateinit var connection: Connection
    private val migration =
        requireNotNull(javaClass.getResource("/db/migration/V390__add_rough_trade_chinchilla_artist.sql")).readText()

    @BeforeAll
    fun migrate() {
        postgres.start()
        flyway(postgres, "389").migrate()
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
    fun `the singer gets chinchilla-2 and headlines the night, and the band keeps chinchilla`() {
        storeAsProduction()

        run()

        billed(NIGHT) shouldContainExactly listOf("chinchilla-2|HEADLINER")
        billed(BAND_NIGHT) shouldContainExactly listOf("chinchilla|HEADLINER")
        artists() shouldContainExactly listOf("chinchilla|Chinchilla", "chinchilla-2|Chinchilla")
    }

    @Test
    fun `it adds no row to a database without the night`() {
        artist("chinchilla")

        run()

        artists() shouldContainExactly listOf("chinchilla|Chinchilla")
    }

    @Test
    fun `it changes nothing in an empty database`() {
        run()

        artists().shouldBeEmpty()
    }

    @Test
    fun `a second run changes nothing`() {
        storeAsProduction()
        run()
        val before = snapshot()

        run()

        snapshot() shouldContainExactly before
    }

    /** The German band's row with a night of its own, and Rough Trade's night with no act, as production held them on 2026-12-24. */
    private fun storeAsProduction() {
        artist("chinchilla")
        night(BAND_NIGHT)
        execute(
            "INSERT INTO events.event_artist (event_id, artist_id, billing_order, role) " +
                "SELECT e.id, a.id, 0, 'HEADLINER' FROM events.event e, events.artist a " +
                "WHERE e.source_id = '$BAND_NIGHT' AND a.slug = 'chinchilla'"
        )
        night(NIGHT)
    }

    private fun night(sourceId: String) =
        execute(
            "INSERT INTO events.event (venue_id, title, slug, event_date, source_id) " +
                "SELECT id, 'Chinchilla', md5('$sourceId'), DATE '2027-01-28', '$sourceId' FROM events.venue"
        )

    private fun artist(slug: String) = execute("INSERT INTO events.artist (name, slug) VALUES ('Chinchilla', '$slug')")

    private fun execute(sql: String) = execute(connection, sql)

    private fun run() = runMigration(connection, migration)

    private fun billed(sourceId: String): List<String> =
        rows(
            connection,
            "SELECT a.slug || '|' || ea.role FROM events.event_artist ea JOIN events.artist a ON a.id = ea.artist_id " +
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
        const val NIGHT = "manual:rough-trade-berlin:2027-01-28-chinchilla"
        const val BAND_NIGHT = "manual:2026-03-14-chinchilla"
    }
}
