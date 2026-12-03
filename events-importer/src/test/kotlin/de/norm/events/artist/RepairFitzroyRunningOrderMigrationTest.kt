package de.norm.events.artist

import de.norm.events.POSTGRES_TEST_IMAGE
import de.norm.events.connect
import de.norm.events.flyway
import de.norm.events.rows
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.testcontainers.postgresql.PostgreSQLContainer
import java.sql.Connection
import java.sql.Statement

/**
 * Runs V310 against Fitzroy's running order of event 16314 as stored (#5843) and a later Fitzroy night where Popon plays a
 * DJ set: the joined act splits into one shared b2b slot and goes, and Popon and Siete Catorce turn LIVE on that night only.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class RepairFitzroyRunningOrderMigrationTest {
    private val postgres = PostgreSQLContainer(POSTGRES_TEST_IMAGE)
    private lateinit var connection: Connection

    @BeforeAll
    fun migrateAndPlant() {
        postgres.start()
        flyway(postgres, "307").migrate()
        connection = connect(postgres)
        connection.createStatement().use { statement ->
            statement.execute("SET search_path TO events")
            statement.execute("INSERT INTO venue (name, slug) VALUES ('Fixture', 'fixture')")
            listOf("Basy Tropikalne", "Popon", "Viiaan + Lloydfears", "Orieta Chrem", "Siete Catorce", "Viiaan").forEach { name ->
                statement.execute("INSERT INTO artist (name, slug) VALUES ('$name', '${slugOf(name)}')")
            }
            plantNight(statement, "fitzroy:last-resort", listOf("basy-tropikalne", "popon", "viiaan-lloydfears", "orieta-chrem", "siete-catorce"))
            plantNight(statement, "fitzroy:later", listOf("popon"))
        }
        flyway(postgres, "310").migrate()
    }

    @AfterAll
    fun stop() {
        connection.close()
        postgres.stop()
    }

    private fun slugOf(name: String): String = name.lowercase().replace(" + ", "-").replace(' ', '-')

    /** One night billing [slugs] as DJs in order, each with an hour's set from 21:00. */
    private fun plantNight(
        statement: Statement,
        sourceId: String,
        slugs: List<String>
    ) {
        statement.execute(
            "INSERT INTO event (venue_id, title, slug, event_date, source_id) " +
                "SELECT id, '$sourceId', '${sourceId.replace(':', '-')}', DATE '2026-12-03', '$sourceId' FROM venue"
        )
        slugs.forEachIndexed { order, slug ->
            statement.execute(
                "INSERT INTO event_artist (event_id, artist_id, role, billing_order, set_start, set_end) " +
                    "SELECT e.id, a.id, 'DJ', $order, TIMESTAMPTZ '2026-12-03 21:00+01' + interval '$order hours', " +
                    "TIMESTAMPTZ '2026-12-03 22:00+01' + interval '$order hours' FROM event e, artist a " +
                    "WHERE e.source_id = '$sourceId' AND a.slug = '$slug'"
            )
        }
    }

    private fun lineup(sourceId: String): List<String> =
        rows(
            connection,
            "SELECT a.slug || '|' || ea.role || '|' || ea.billing_order || '|' || coalesce(ea.slot::text, '-') || '|' || " +
                "to_char(ea.set_start AT TIME ZONE 'Europe/Berlin', 'HH24:MI') " +
                "FROM events.event_artist ea JOIN events.artist a ON a.id = ea.artist_id JOIN events.event e ON e.id = ea.event_id " +
                "WHERE e.source_id = '$sourceId' ORDER BY ea.billing_order, a.slug"
        ) { it.getString(1) }

    @Test
    fun `the joined act splits into one slot and the live acts turn LIVE`() {
        lineup("fitzroy:last-resort") shouldContainExactly
            listOf(
                "basy-tropikalne|DJ|0|-|21:00",
                "popon|LIVE|1|-|22:00",
                "viiaan|DJ|2|1|23:00",
                "lloydfears|DJ|3|1|23:00",
                "orieta-chrem|DJ|4|-|00:00",
                "siete-catorce|LIVE|5|-|01:00"
            )
    }

    @Test
    fun `another night stays as it was`() {
        lineup("fitzroy:later") shouldContainExactly listOf("popon|DJ|0|-|21:00")
    }

    @Test
    fun `the joined row goes and Lloydfears gets a row`() {
        rows(connection, "SELECT slug FROM events.artist WHERE slug IN ('viiaan-lloydfears', 'viiaan', 'lloydfears')") {
            it.getString(1)
        } shouldContainExactlyInAnyOrder listOf("viiaan", "lloydfears")
    }
}
