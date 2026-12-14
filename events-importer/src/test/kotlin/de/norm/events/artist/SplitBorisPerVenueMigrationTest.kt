package de.norm.events.artist

import de.norm.events.POSTGRES_TEST_IMAGE
import de.norm.events.connect
import de.norm.events.flyway
import de.norm.events.rows
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.testcontainers.postgresql.PostgreSQLContainer
import java.sql.Connection

/** Runs V351 against the band Boris and its DJ billings, planted on a database migrated to before it (#6530). */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class SplitBorisPerVenueMigrationTest {
    private val postgres = PostgreSQLContainer(POSTGRES_TEST_IMAGE)
    private lateinit var connection: Connection

    /** The production billings of artist 313, by `sourceId`; the event is named for its production id. */
    private val billings =
        mapOf(
            "e281" to "binuu:2026-10-30-boris",
            "e12480" to "berghain:12480",
            "e1536" to "der_weisse_hase:2025-12-20-damonenball",
            "e18221" to "der_weisse_hase:2026-12-19-damonenball",
            "e310" to "duncker:2025-10-06-dark-monday",
            "e3592" to "duncker:2025-12-01-dark-monday",
            "e7597" to "duncker:2026-03-02-dark-monday",
            "e13437" to "duncker:2026-12-15-dark-monday",
            "kantine" to "kantine_am_berghain:9999"
        )

    @BeforeAll
    fun migrateAndPlant() {
        postgres.start()
        connection = connect(postgres)
        flyway(postgres, "350").migrate()
        connection.createStatement().use { statement ->
            statement.execute("SET search_path TO events")
            statement.execute(
                "INSERT INTO venue (name, slug, address, city, postal_code) VALUES ('Club', 'club', 'Somewhere 1', 'Berlin', '10999')"
            )
            statement.execute(
                "INSERT INTO artist (name, slug, musicbrainz_id, musicbrainz_match) " +
                    "VALUES ('Boris', 'boris', '57652bf8-0000-4000-8000-000000000000', 'EXACT')"
            )
            statement.execute("INSERT INTO artist (name, slug) VALUES ('Wilco', 'wilco')")
            billings.forEach { (slug, sourceId) ->
                statement.execute(
                    """
                    INSERT INTO event (venue_id, title, event_type, slug, event_date, source_id)
                    SELECT id, '$slug', 'PARTY', '$slug', DATE '2026-12-19', '$sourceId' FROM venue WHERE slug = 'club'
                    """.trimIndent()
                )
                statement.execute(
                    """
                    INSERT INTO event_artist (event_id, artist_id, role, billing_order)
                    SELECT e.id, a.id, 'HEADLINER', 0 FROM event e, artist a WHERE e.slug = '$slug' AND a.slug = 'boris'
                    """.trimIndent()
                )
            }
            // Another act on a Duncker night stays where it is.
            statement.execute(
                """
                INSERT INTO event_artist (event_id, artist_id, role, billing_order)
                SELECT e.id, a.id, 'HEADLINER', 1 FROM event e, artist a WHERE e.slug = 'e13437' AND a.slug = 'wilco'
                """.trimIndent()
            )
        }
        flyway(postgres, "351").migrate()
    }

    @AfterAll
    fun stop() {
        connection.close()
        postgres.stop()
    }

    @Test
    fun `each club's nights bill its own Boris, and the band keeps Bi Nuu`() {
        val billed =
            rows(
                connection,
                """
                SELECT e.slug, a.slug FROM events.event_artist ea
                JOIN events.event e ON e.id = ea.event_id JOIN events.artist a ON a.id = ea.artist_id
                """.trimIndent()
            ) { it.getString(1) to it.getString(2) }

        billed shouldContainExactlyInAnyOrder
            listOf(
                "e281" to "boris",
                "kantine" to "boris",
                "e12480" to "boris-berghain",
                "e1536" to "boris-weisser-hase",
                "e18221" to "boris-weisser-hase",
                "e310" to "boris-duncker",
                "e3592" to "boris-duncker",
                "e7597" to "boris-duncker",
                "e13437" to "boris-duncker",
                "e13437" to "wilco"
            )
    }

    @Test
    fun `the new rows are named Boris and carry no MusicBrainz id, and the band keeps its own`() {
        val artists =
            rows(connection, "SELECT slug, name, musicbrainz_id FROM events.artist WHERE name = 'Boris'") {
                it.getString(1) to (it.getString(2) to it.getString(3))
            }.toMap()

        assertSoftly {
            artists.keys shouldBe setOf("boris", "boris-berghain", "boris-weisser-hase", "boris-duncker")
            artists.getValue("boris").second shouldBe "57652bf8-0000-4000-8000-000000000000"
            artists
                .filterKeys { it != "boris" }
                .values
                .map { it.second }
                .toSet() shouldBe setOf(null)
        }
    }

    @Test
    fun `the stored slugs are the ones the normalizer now gives each club's billing`() {
        val billedBoris =
            rows(
                connection,
                """
                SELECT e.slug, a.slug FROM events.event_artist ea
                JOIN events.event e ON e.id = ea.event_id JOIN events.artist a ON a.id = ea.artist_id
                WHERE a.name = 'Boris'
                """.trimIndent()
            ) { it.getString(1) to it.getString(2) }.toMap()

        billedBoris shouldBe billings.mapValues { (_, sourceId) -> artistSlugFor("Boris", sourceId) }
    }
}
