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
 * Runs V319 against the fused row of event 7711, billed between two other acts beside a stored `wewerka` row, then
 * again where the row is absent and where another source bills it too (#5992).
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class SplitKaterFeelxWewerkaMigrationTest {
    private val postgres = PostgreSQLContainer(POSTGRES_TEST_IMAGE)
    private lateinit var connection: Connection
    private var wewerkaId = 0L

    @BeforeAll
    fun migrateAndPlant() {
        postgres.start()
        flyway(postgres, "318").migrate()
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
                "INSERT INTO artist (name, slug, musicbrainz_id, musicbrainz_match) VALUES ('Opener', 'opener', NULL, 'UNCHECKED'), " +
                    "('Closer', 'closer', NULL, 'UNCHECKED'), ('Wewerka', 'wewerka', '$MBID', 'EXACT')"
            )
            statement.execute("INSERT INTO accounts.account (id, email, locale) VALUES ('$ACCOUNT', 'one@example.de', 'de')")
        }
        wewerkaId = artistIds("wewerka").single()
        plantFused()
        bill("opener", KATER_NIGHT, 0, "22:00")
        bill(FUSED, KATER_NIGHT, 1, "23:00")
        bill("closer", KATER_NIGHT, 2, "23:30")
        connection.createStatement().use {
            it.execute(
                "INSERT INTO accounts.follow (account_id, kind, entity_id) SELECT '$ACCOUNT'::uuid, 'artist', id FROM events.artist WHERE slug = '$FUSED'"
            )
        }
        flyway(postgres, "319").migrate()
    }

    @AfterAll
    fun stop() {
        connection.close()
        postgres.stop()
    }

    @Test
    fun `each DJ takes the fused act's place with its role, stage and set time, and the later act moves down`() {
        lineup(KATER_NIGHT) shouldContainExactly
            listOf("opener|0|DJ|HOPPER|22:00|00:30", "feelx|1|DJ|HOPPER|23:00|01:30", "wewerka|2|DJ|HOPPER|23:00|01:30", "closer|3|DJ|HOPPER|23:30|02:00")
        rows(connection, "SELECT name FROM events.artist WHERE slug = 'feelx'") { it.getString(1) } shouldContainExactly listOf("feelx")
    }

    @Test
    fun `the prefix is Kater's and the new row's slug is the one an import resolves the name to`() {
        EventSource.KATER.sourceIdPrefix shouldBe "$PREFIX:"
        artistSlugFor("feelx", "$PREFIX:night") shouldBe "feelx"
        canonicalArtistName("feelx") shouldBe "feelx"
    }

    @Test
    fun `the stored wewerka row is reused, not doubled`() {
        artistIds("wewerka") shouldContainExactly listOf(wewerkaId)
        rows(connection, "SELECT musicbrainz_id FROM events.artist WHERE slug = 'wewerka'") { it.getString(1) } shouldContainExactly listOf(MBID)
    }

    @Test
    fun `the fused row billed only by Kater goes, and its follower follows the first DJ`() {
        artistIds(FUSED).shouldBeEmpty()
        rows(
            connection,
            "SELECT a.slug FROM accounts.follow f JOIN events.artist a ON a.id = f.entity_id WHERE f.kind = 'artist'"
        ) { it.getString(1) } shouldContainExactly listOf("feelx")
    }

    @Test
    fun `a fused row another source bills too stays with that billing`() {
        plantFused()
        bill(FUSED, SECOND_KATER_NIGHT, 0, "23:00")
        bill(FUSED, OTHER_SOURCE_NIGHT, 0, "23:00")
        try {
            rerun()
            artistIds(FUSED).size shouldBe 1
            lineup(OTHER_SOURCE_NIGHT) shouldContainExactly listOf("$FUSED|0|DJ|HOPPER|23:00|01:30")
            lineup(SECOND_KATER_NIGHT) shouldContainExactly listOf("feelx|0|DJ|HOPPER|23:00|01:30", "wewerka|1|DJ|HOPPER|23:00|01:30")
            artistIds("wewerka") shouldContainExactly listOf(wewerkaId)
        } finally {
            connection.createStatement().use {
                it.execute("DELETE FROM events.artist WHERE slug = '$FUSED'")
                it.execute(
                    "DELETE FROM events.event_artist ea USING events.event e " +
                        "WHERE e.id = ea.event_id AND e.source_id IN ('$SECOND_KATER_NIGHT', '$OTHER_SOURCE_NIGHT')"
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
        connection.createStatement().use { it.execute("INSERT INTO events.artist (name, slug) VALUES ('feelx, Wewerka', '$FUSED')") }
    }

    /** A DJ link on the HOPPER floor of [sourceId], its set starting at [start] UTC on the event's date and lasting two and a half hours. */
    private fun bill(
        artistSlug: String,
        sourceId: String,
        order: Int,
        start: String
    ) {
        connection.createStatement().use {
            it.execute(
                "INSERT INTO events.event_artist (event_id, artist_id, role, billing_order, stage, set_start, set_end) " +
                    "SELECT e.id, a.id, 'DJ', $order, 'HOPPER', TIMESTAMPTZ '2026-12-04 $start+00', " +
                    "TIMESTAMPTZ '2026-12-04 $start+00' + INTERVAL '150 minutes' " +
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
                statement.execute(requireNotNull(javaClass.getResource("/db/migration/V319__split_kater_feelx_wewerka.sql")).readText())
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
            "SELECT concat_ws('|', a.slug, ea.billing_order, ea.role, ea.stage, " +
                "to_char(ea.set_start AT TIME ZONE 'UTC', 'HH24:MI'), to_char(ea.set_end AT TIME ZONE 'UTC', 'HH24:MI')) " +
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
        const val PREFIX = "kater"
        const val FUSED = "feelx-wewerka"
        const val KATER_NIGHT = "$PREFIX:2026-12-04-moodmusic"
        const val SECOND_KATER_NIGHT = "$PREFIX:2026-12-11-second-night"
        const val OTHER_SOURCE_NIGHT = "fitzroy:2026-12-04-night"
        const val MBID = "00000000-0000-4000-8000-000000000002"
        const val ACCOUNT = "00000000-0000-0000-0000-000000000001"
        val EVENTS = listOf(KATER_NIGHT, SECOND_KATER_NIGHT, OTHER_SOURCE_NIGHT)
    }
}
