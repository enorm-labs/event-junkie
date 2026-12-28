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

/** Runs V399 against Zig Zag's 2026-12-30 night, which bills the trio under its booking note (#7544). */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class MoveMattiKleinOffBookingNoteMigrationTest {
    private val postgres = PostgreSQLContainer(POSTGRES_TEST_IMAGE)
    private lateinit var connection: Connection
    private val migration =
        requireNotNull(javaClass.getResource("/db/migration/V399__move_matti_klein_off_the_booking_note.sql")).readText()

    @BeforeAll
    fun migrateAndPlant() {
        postgres.start()
        flyway(postgres, "398").migrate()
        connection = connect(postgres)
        execute(connection, "INSERT INTO events.venue (name, slug) VALUES ('Zig Zag Jazz Club', 'zig-zag-jazz-club')")
        night(NIGHT, "$TRIO (Reservierungen noch möglich!)", "2026-12-30")
        night(EARLIER, TRIO, "2026-06-12")
        night(TOBY, "Toby's Birthday Bash Dream Band (Reservierungen noch möglich!)", "2027-01-09")
        listOf(TRIO to "matti-klein-soul-trio", "$TRIO (Reservierungen noch möglich!)" to NOTED).forEach { (name, slug) ->
            execute(connection, "INSERT INTO events.artist (name, slug) VALUES ('$name', '$slug')")
        }
        bill(NOTED, NIGHT)
        bill("matti-klein-soul-trio", EARLIER)
        execute(connection, "INSERT INTO accounts.account (id, email, locale) VALUES ('$ACCOUNT', 'one@example.de', 'de')")
        execute(
            connection,
            "INSERT INTO accounts.follow (account_id, kind, entity_id) SELECT '$ACCOUNT'::uuid, 'artist', id FROM events.artist WHERE slug = '$NOTED'"
        )
        flyway(postgres, "399").migrate()
    }

    @AfterAll
    fun stop() {
        connection.close()
        postgres.stop()
    }

    @Test
    fun `the night takes the trio's title and row as its headliner, and the noted row goes with its follower moved`() {
        assertSoftly {
            title(NIGHT) shouldBe TRIO
            lineup(NIGHT) shouldContainExactly listOf("matti-klein-soul-trio|HEADLINER|0")
            lineup(EARLIER) shouldContainExactly listOf("matti-klein-soul-trio|HEADLINER|0")
            rows(connection, "SELECT slug FROM events.artist ORDER BY slug") { it.getString(1) } shouldContainExactly listOf("matti-klein-soul-trio")
            rows(
                connection,
                "SELECT a.slug FROM accounts.follow f JOIN events.artist a ON a.id = f.entity_id WHERE f.kind = 'artist'"
            ) { it.getString(1) } shouldContainExactly listOf("matti-klein-soul-trio")
            title(TOBY) shouldBe "Toby's Birthday Bash Dream Band (Reservierungen noch möglich!)"
        }
    }

    @Test
    fun `a second run changes nothing`() {
        val before = snapshot()
        runMigration(connection, migration)
        snapshot() shouldContainExactly before
    }

    @Test
    fun `a same-slug noted row another source bills stays, and only the Zig Zag link moves`() {
        execute(connection, "INSERT INTO events.artist (name, slug) VALUES ('$TRIO (Reservierungen noch möglich!)', '$NOTED')")
        night(ELSEWHERE, "Elsewhere", "2027-02-01")
        bill(NOTED, ELSEWHERE)
        bill(NOTED, NIGHT, order = 1)
        try {
            runMigration(connection, migration)
            assertSoftly {
                lineup(ELSEWHERE) shouldContainExactly listOf("$NOTED|HEADLINER|0")
                lineup(NIGHT) shouldContainExactly listOf("matti-klein-soul-trio|HEADLINER|0")
            }
        } finally {
            execute(connection, "DELETE FROM events.event WHERE source_id = '$ELSEWHERE'")
            execute(connection, "DELETE FROM events.artist WHERE slug = '$NOTED'")
        }
    }

    @Test
    fun `the slugs in the file are the ones the names take`() {
        assertSoftly {
            SlugGenerator.slugify("$TRIO (Reservierungen noch möglich!)") shouldBe NOTED
            SlugGenerator.slugify(TRIO) shouldBe "matti-klein-soul-trio"
        }
    }

    private fun night(
        sourceId: String,
        title: String,
        date: String
    ) {
        execute(
            connection,
            "INSERT INTO events.event (venue_id, title, slug, event_date, source_id) " +
                "SELECT id, \$t\$$title\$t\$, '$date-${sourceId.substringAfter(':')}', DATE '$date', '$sourceId' FROM events.venue"
        )
    }

    private fun bill(
        artistSlug: String,
        sourceId: String,
        order: Int = 0
    ) {
        execute(
            connection,
            "INSERT INTO events.event_artist (event_id, artist_id, role, billing_order, title_derived) " +
                "SELECT e.id, a.id, 'HEADLINER', $order, TRUE FROM events.event e, events.artist a " +
                "WHERE e.source_id = '$sourceId' AND a.slug = '$artistSlug'"
        )
    }

    private fun title(sourceId: String): String = rows(connection, "SELECT title FROM events.event WHERE source_id = '$sourceId'") { it.getString(1) }.single()

    private fun lineup(sourceId: String): List<String> =
        rows(
            connection,
            "SELECT concat(a.slug, '|', ea.role, '|', ea.billing_order) FROM events.event_artist ea " +
                "JOIN events.artist a ON a.id = ea.artist_id JOIN events.event e ON e.id = ea.event_id " +
                "WHERE e.source_id = '$sourceId' ORDER BY ea.billing_order, a.slug"
        ) { it.getString(1) }

    /** Every event, artist, link and follow, as text. */
    private fun snapshot(): List<String> =
        rows(
            connection,
            "SELECT line FROM (SELECT 'event ' || e::text AS line FROM events.event e " +
                "UNION ALL SELECT 'artist ' || a::text FROM events.artist a " +
                "UNION ALL SELECT 'link ' || ea::text FROM events.event_artist ea " +
                "UNION ALL SELECT 'follow ' || f::text FROM accounts.follow f) all_rows ORDER BY line"
        ) { it.getString(1) }

    private companion object {
        const val TRIO = "Matti Klein Soul Trio"
        const val NOTED = "matti-klein-soul-trio-reservierungen-noch-moglich"
        const val NIGHT = "zig_zag_jazz_club:mattikleinsoul26"
        const val EARLIER = "zig_zag_jazz_club:mattiklein"
        const val TOBY = "zig_zag_jazz_club:backy27"
        const val ELSEWHERE = "a_trane:elsewhere"
        const val ACCOUNT = "00000000-0000-0000-0000-000000000001"
    }
}
