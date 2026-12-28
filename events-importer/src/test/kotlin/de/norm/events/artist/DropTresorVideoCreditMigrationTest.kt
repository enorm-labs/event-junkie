package de.norm.events.artist

import de.norm.events.POSTGRES_TEST_IMAGE
import de.norm.events.connect
import de.norm.events.execute
import de.norm.events.flyway
import de.norm.events.rows
import de.norm.events.runMigration
import de.norm.events.slug.SlugGenerator
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.testcontainers.postgresql.PostgreSQLContainer
import java.sql.Connection

/** Runs V398 against the four Tresor nights that bill the video credit beside six DJs (#7540). */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class DropTresorVideoCreditMigrationTest {
    private val postgres = PostgreSQLContainer(POSTGRES_TEST_IMAGE)
    private lateinit var connection: Connection
    private val migration =
        requireNotNull(javaClass.getResource("/db/migration/V398__drop_tresor_video_credit_artist.sql")).readText()

    @BeforeAll
    fun migrateAndPlant() {
        postgres.start()
        flyway(postgres, "397").migrate()
        connection = connect(postgres)
        execute(connection, "INSERT INTO events.venue (name, slug) VALUES ('Tresor', 'tresor')")
        NIGHTS.forEach { sourceId ->
            execute(
                connection,
                "INSERT INTO events.event (venue_id, title, slug, event_date, source_id) " +
                    "SELECT venue.id, 'Night', night.slug, to_date(left(night.slug, 8), 'YYYYMMDD'), '$sourceId' " +
                    "FROM events.venue, (SELECT '${sourceId.substringAfter(':')}' AS slug) night"
            )
        }
        (DJS + CREDIT).forEach { slug -> execute(connection, "INSERT INTO events.artist (name, slug) VALUES ('$slug', '$slug')") }
        NIGHTS.forEach { sourceId -> (DJS + CREDIT).forEachIndexed { order, slug -> bill(slug, sourceId, order) } }
        flyway(postgres, "398").migrate()
    }

    @AfterAll
    fun stop() {
        connection.close()
        postgres.stop()
    }

    @Test
    fun `the credit and its four links go, and the six DJs stay billed on every night`() {
        assertSoftly {
            rows(connection, "SELECT slug FROM events.artist ORDER BY slug") { it.getString(1) } shouldContainExactly DJS.sorted()
            NIGHTS.forEach { sourceId -> lineup(sourceId) shouldContainExactly DJS.sorted() }
            rows(connection, "SELECT count(*) FROM events.event") { it.getInt(1) }.single() shouldBe NIGHTS.size
        }
    }

    @Test
    fun `a same-slug row another source bills stays`() {
        execute(connection, "INSERT INTO events.artist (name, slug) VALUES ('$CREDIT', '$CREDIT')")
        execute(
            connection,
            "INSERT INTO events.event (venue_id, title, slug, event_date, source_id) " +
                "SELECT id, 'Elsewhere', 'elsewhere', DATE '2027-01-09', 'berghain:elsewhere' FROM events.venue"
        )
        bill(CREDIT, "berghain:elsewhere", 1)
        try {
            runMigration(connection, migration)
            rows(connection, "SELECT slug FROM events.artist WHERE slug = '$CREDIT'") { it.getString(1) } shouldContainExactly listOf(CREDIT)
        } finally {
            execute(connection, "DELETE FROM events.event WHERE source_id = 'berghain:elsewhere'")
            execute(connection, "DELETE FROM events.artist WHERE slug = '$CREDIT'")
        }
    }

    @Test
    fun `the slug in the file is the one the name takes`() {
        SlugGenerator.slugify("Live Video Performance by Pixelflowers") shouldBe CREDIT
    }

    private fun bill(
        artistSlug: String,
        sourceId: String,
        order: Int
    ) {
        execute(
            connection,
            "INSERT INTO events.event_artist (event_id, artist_id, billing_order, title_derived) " +
                "SELECT e.id, a.id, $order, FALSE FROM events.event e, events.artist a " +
                "WHERE e.source_id = '$sourceId' AND a.slug = '$artistSlug'"
        )
    }

    private fun lineup(sourceId: String): List<String> =
        rows(
            connection,
            "SELECT a.slug FROM events.event_artist ea JOIN events.artist a ON a.id = ea.artist_id " +
                "JOIN events.event e ON e.id = ea.event_id WHERE e.source_id = '$sourceId' ORDER BY a.slug"
        ) { it.getString(1) }

    private companion object {
        const val CREDIT = "live-video-performance-by-pixelflowers"
        val DJS = listOf("morgenstern", "augusto-taito", "shaleen", "dj-westfa", "floorplan", "fjaak")
        val NIGHTS =
            listOf(
                "tresor:20261228-tresor-invites-floorplan-x-fjaak",
                "tresor:20261229-night",
                "tresor:20261230-night",
                "tresor:20261231-new-years-eve"
            )
    }
}
