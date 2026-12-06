package de.norm.events.artist

import de.norm.events.POSTGRES_TEST_IMAGE
import de.norm.events.connect
import de.norm.events.flyway
import de.norm.events.rows
import de.norm.events.scraper.EventSource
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
 * Runs V321 against the fused headliner of the two Uber Arena nights beside the stored orchestra row, the second night
 * with a support act after it, then again where the row is absent and where another source bills it too (#6046).
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class SplitSdpCapitalDanceOrchestraMigrationTest {
    private val postgres = PostgreSQLContainer(POSTGRES_TEST_IMAGE)
    private lateinit var connection: Connection
    private var orchestraId = 0L

    @BeforeAll
    fun migrateAndPlant() {
        postgres.start()
        flyway(postgres, "320").migrate()
        connection = connect(postgres)
        connection.createStatement().use { statement ->
            statement.execute("SET search_path TO events")
            statement.execute("INSERT INTO venue (name, slug) VALUES ('Fixture', 'fixture')")
            EVENTS.forEachIndexed { index, sourceId ->
                statement.execute(
                    "INSERT INTO event (venue_id, title, slug, event_date, source_id) " +
                        "SELECT id, 'Night', 'night-$index', DATE '2026-12-04', '$sourceId' FROM venue"
                )
            }
            statement.execute(
                "INSERT INTO artist (name, slug, musicbrainz_id, musicbrainz_match) VALUES ('Support', 'support', NULL, 'UNCHECKED'), " +
                    "('The Capital Dance Orchestra', '$ORCHESTRA', '$MBID', 'EXACT')"
            )
            statement.execute("INSERT INTO accounts.account (id, email, locale) VALUES ('$ACCOUNT', 'one@example.de', 'de')")
        }
        orchestraId = artistIds(ORCHESTRA).single()
        plantFused()
        bill(FUSED, FIRST_NIGHT, 0, "HEADLINER")
        bill(FUSED, SECOND_NIGHT, 0, "HEADLINER")
        bill("support", SECOND_NIGHT, 1, "SUPPORT")
        connection.createStatement().use {
            it.execute(
                "INSERT INTO accounts.follow (account_id, kind, entity_id) SELECT '$ACCOUNT'::uuid, 'artist', id FROM events.artist WHERE slug = '$FUSED'"
            )
        }
        flyway(postgres, "321").migrate()
    }

    @AfterAll
    fun stop() {
        connection.close()
        postgres.stop()
    }

    @Test
    fun `both nights bill SDP then the orchestra with the fused act's role, and the later act moves down`() {
        lineup(FIRST_NIGHT) shouldContainExactly listOf("sdp|0|HEADLINER", "$ORCHESTRA|1|HEADLINER")
        lineup(SECOND_NIGHT) shouldContainExactly listOf("sdp|0|HEADLINER", "$ORCHESTRA|1|HEADLINER", "support|2|SUPPORT")
        rows(connection, "SELECT name FROM events.artist WHERE slug = 'sdp'") { it.getString(1) } shouldContainExactly listOf("SDP")
    }

    @Test
    fun `the prefix is the Uber Arena's and the new row's slug is the one an import resolves the name to`() {
        EventSource.UBER_ARENA.sourceIdPrefix shouldBe "$PREFIX:"
        artistSlugFor("SDP", "$PREFIX:night") shouldBe "sdp"
        canonicalArtistName("SDP") shouldBe "SDP"
        artistSlugFor("The Capital Dance Orchestra", "$PREFIX:night") shouldBe ORCHESTRA
    }

    @Test
    fun `the stored orchestra row is reused, not doubled`() {
        artistIds(ORCHESTRA) shouldContainExactly listOf(orchestraId)
        rows(connection, "SELECT musicbrainz_id FROM events.artist WHERE slug = '$ORCHESTRA'") { it.getString(1) } shouldContainExactly listOf(MBID)
    }

    @Test
    fun `the fused row billed only by the Uber Arena goes, and its follower follows SDP`() {
        artistIds(FUSED).shouldBeEmpty()
        rows(
            connection,
            "SELECT a.slug FROM accounts.follow f JOIN events.artist a ON a.id = f.entity_id WHERE f.kind = 'artist'"
        ) { it.getString(1) } shouldContainExactly listOf("sdp")
    }

    @Test
    fun `a fused row another source bills too stays with that billing`() {
        plantFused()
        bill(FUSED, THIRD_NIGHT, 0, "HEADLINER")
        bill(FUSED, OTHER_SOURCE_NIGHT, 0, "HEADLINER")
        try {
            rerun()
            artistIds(FUSED).size shouldBe 1
            lineup(OTHER_SOURCE_NIGHT) shouldContainExactly listOf("$FUSED|0|HEADLINER")
            lineup(THIRD_NIGHT) shouldContainExactly listOf("sdp|0|HEADLINER", "$ORCHESTRA|1|HEADLINER")
            artistIds(ORCHESTRA) shouldContainExactly listOf(orchestraId)
        } finally {
            connection.createStatement().use {
                it.execute("DELETE FROM events.artist WHERE slug = '$FUSED'")
                it.execute(
                    "DELETE FROM events.event_artist ea USING events.event e " +
                        "WHERE e.id = ea.event_id AND e.source_id IN ('$THIRD_NIGHT', '$OTHER_SOURCE_NIGHT')"
                )
            }
        }
    }

    @Test
    fun `it changes nothing where the row is absent, and a second run changes nothing`() {
        val before = snapshot()
        rerun()
        rerun()
        snapshot() shouldContainExactly before
    }

    private fun plantFused() {
        connection.createStatement().use {
            it.execute("INSERT INTO events.artist (name, slug) VALUES ('SDP & The Capital Dance Orchestra', '$FUSED')")
        }
    }

    /** A link of [role] on [sourceId], with no stage and no set time, as the arena's page gives none. */
    private fun bill(
        artistSlug: String,
        sourceId: String,
        order: Int,
        role: String
    ) {
        connection.createStatement().use {
            it.execute(
                "INSERT INTO events.event_artist (event_id, artist_id, role, billing_order) " +
                    "SELECT e.id, a.id, '$role', $order " +
                    "FROM events.event e, events.artist a WHERE e.source_id = '$sourceId' AND a.slug = '$artistSlug'"
            )
        }
    }

    /** The migration's statements again in one transaction, as Flyway runs them: its temporary tables drop on commit. */
    private fun rerun() {
        connection.autoCommit = false
        try {
            connection.createStatement().use { statement ->
                statement.execute("SET LOCAL search_path TO events")
                statement.execute(requireNotNull(javaClass.getResource("/db/migration/V321__split_sdp_capital_dance_orchestra.sql")).readText())
            }
            connection.commit()
        } finally {
            connection.autoCommit = true
        }
    }

    private fun artistIds(slug: String): List<Long> = rows(connection, "SELECT id FROM events.artist WHERE slug = '$slug'") { it.getLong(1) }

    private fun lineup(sourceId: String): List<String> =
        rows(
            connection,
            "SELECT concat_ws('|', a.slug, ea.billing_order, ea.role) " +
                "FROM events.event_artist ea JOIN events.artist a ON a.id = ea.artist_id JOIN events.event e ON e.id = ea.event_id " +
                "WHERE e.source_id = '$sourceId' ORDER BY ea.billing_order"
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
        const val PREFIX = "uber_arena"
        const val FUSED = "sdp-the-capital-dance-orchestra"
        const val ORCHESTRA = "the-capital-dance-orchestra"
        const val FIRST_NIGHT = "$PREFIX:$FUSED/2026-12-04-1930"
        const val SECOND_NIGHT = "$PREFIX:$FUSED/2026-12-05-1930"
        const val THIRD_NIGHT = "$PREFIX:$FUSED/2026-12-12-1930"
        const val OTHER_SOURCE_NIGHT = "fitzroy:2026-12-04-night"
        const val MBID = "00000000-0000-4000-8000-000000000002"
        const val ACCOUNT = "00000000-0000-0000-0000-000000000001"
        val EVENTS = listOf(FIRST_NIGHT, SECOND_NIGHT, THIRD_NIGHT, OTHER_SOURCE_NIGHT)
    }
}
