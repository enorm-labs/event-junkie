package de.norm.events.artist

import de.norm.events.POSTGRES_TEST_IMAGE
import de.norm.events.connect
import de.norm.events.flyway
import de.norm.events.rows
import de.norm.events.scraper.EventSource
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldStartWith
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.testcontainers.postgresql.PostgreSQLContainer
import java.sql.Connection

/** Runs V386 against the two Delphi nights that billed the house series, and where the nights or the rows are absent. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class UnbillDelphisOrakelMigrationTest {
    private val postgres = PostgreSQLContainer(POSTGRES_TEST_IMAGE)
    private lateinit var connection: Connection
    private val migration = requireNotNull(javaClass.getResource("/db/migration/V386__unbill_delphis_orakel.sql")).readText()

    @BeforeAll
    fun migrate() {
        postgres.start()
        flyway(postgres, "385").migrate()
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
    fun `both nights bill the act alone at the top, and the series row goes`() {
        storeBothNights()

        run()

        lineup(TRISTANO_NIGHT) shouldContainExactly listOf("tristano|0|HEADLINER")
        lineup(YATOUJI_NIGHT) shouldContainExactly listOf("hedi-yatouji|0|HEADLINER")
        artists() shouldContainExactly listOf("hedi-yatouji", "tristano")
    }

    @Test
    fun `the series row stays while another night bills it`() {
        storeBothNights()
        night(OTHER_NIGHT)
        bill(SERIES, OTHER_NIGHT, 0)

        run()

        lineup(YATOUJI_NIGHT) shouldContainExactly listOf("hedi-yatouji|0|HEADLINER")
        lineup(OTHER_NIGHT) shouldContainExactly listOf("$SERIES|0|HEADLINER")
        artists() shouldContainExactly listOf(SERIES, "hedi-yatouji", "tristano")
    }

    @Test
    fun `a night already billed right keeps its line-up`() {
        night(YATOUJI_NIGHT)
        artist("hedi-yatouji", "Hedi Yatouji")
        artist(SERIES, "Delphis Orakel")
        bill("hedi-yatouji", YATOUJI_NIGHT, 0)

        run()

        lineup(YATOUJI_NIGHT) shouldContainExactly listOf("hedi-yatouji|0|HEADLINER")
        artists() shouldContainExactly listOf(SERIES, "hedi-yatouji")
    }

    @Test
    fun `it changes nothing in a database without the nights or the row`() {
        run()

        artists().shouldBeEmpty()
    }

    @Test
    fun `a second run changes nothing`() {
        storeBothNights()
        run()
        val before = snapshot()

        run()

        snapshot() shouldContainExactly before
    }

    @Test
    fun `the source ids are the ones the importer writes`() {
        listOf(TRISTANO_NIGHT, YATOUJI_NIGHT).forEach {
            migration shouldContain "'$it'"
            it shouldStartWith EventSource.THEATER_IM_DELPHI.sourceIdPrefix
        }
    }

    /** The two nights as production stored them on 2026-12-22: the series at 0, the act at 1. */
    private fun storeBothNights() {
        artist(SERIES, "Delphis Orakel")
        artist("tristano", "TRISTANO")
        artist("hedi-yatouji", "Hedi Yatouji")
        night(TRISTANO_NIGHT)
        night(YATOUJI_NIGHT)
        bill(SERIES, TRISTANO_NIGHT, 0)
        bill("tristano", TRISTANO_NIGHT, 1)
        bill(SERIES, YATOUJI_NIGHT, 0)
        bill("hedi-yatouji", YATOUJI_NIGHT, 1)
    }

    private fun night(sourceId: String) =
        execute(
            "INSERT INTO events.event (venue_id, title, slug, event_date, source_id) " +
                "SELECT id, 'Night', md5('$sourceId'), DATE '2026-12-08', '$sourceId' FROM events.venue"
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

    private fun execute(sql: String) {
        connection.createStatement().use { it.execute(sql) }
    }

    /** The migration's statements in one transaction, as Flyway runs them: its temporary table drops on commit. */
    private fun run() {
        connection.autoCommit = false
        try {
            connection.createStatement().use { statement ->
                statement.execute("SET LOCAL search_path TO events")
                statement.execute(migration)
            }
            connection.commit()
        } finally {
            connection.autoCommit = true
        }
    }

    private fun lineup(sourceId: String): List<String> =
        rows(
            connection,
            "SELECT concat_ws('|', a.slug, ea.billing_order, ea.role) FROM events.event_artist ea " +
                "JOIN events.artist a ON a.id = ea.artist_id JOIN events.event e ON e.id = ea.event_id " +
                "WHERE e.source_id = '$sourceId' ORDER BY ea.billing_order"
        ) { it.getString(1) }

    private fun artists(): List<String> = rows(connection, "SELECT slug FROM events.artist ORDER BY slug") { it.getString(1) }

    /** Every artist and link, as text. */
    private fun snapshot(): List<String> =
        rows(
            connection,
            "SELECT line FROM (SELECT 'artist ' || a::text AS line FROM events.artist a " +
                "UNION ALL SELECT 'link ' || ea::text FROM events.event_artist ea) all_rows ORDER BY line"
        ) { it.getString(1) }

    private companion object {
        const val SERIES = "delphis-orakel"
        const val TRISTANO_NIGHT = "theater_im_delphi:569/2026-12-08-18:00"
        const val YATOUJI_NIGHT = "theater_im_delphi:581/2027-01-15-18:00"
        const val OTHER_NIGHT = "theater_im_delphi:600/2027-02-12-18:00"
    }
}
