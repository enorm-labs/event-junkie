package de.norm.events.artist

import de.norm.events.POSTGRES_TEST_IMAGE
import de.norm.events.connect
import de.norm.events.flyway
import de.norm.events.rows
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.stripArtistSuffix
import de.norm.events.slug.SlugGenerator
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.testcontainers.postgresql.PostgreSQLContainer
import java.sql.Connection

/** Runs V381 against the row that carried the all-night note, and where the row is absent or another source bills it. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class MoveRicardoRodriguezMigrationTest {
    private val postgres = PostgreSQLContainer(POSTGRES_TEST_IMAGE)
    private lateinit var connection: Connection
    private val migration = requireNotNull(javaClass.getResource("/db/migration/V381__move_ricardo_rodriguez_off_the_all_night_note.sql")).readText()

    @BeforeAll
    fun migrate() {
        postgres.start()
        flyway(postgres, "381").migrate()
        connection = connect(postgres)
        execute("INSERT INTO events.venue (name, slug) VALUES ('Fixture', 'fixture')")
        execute("INSERT INTO accounts.account (id, email, locale) VALUES ('$ACCOUNT', 'one@example.de', 'de')")
        listOf(CHRISTMAS, OTHER_NIGHT, OTHER_SOURCE).forEachIndexed { index, sourceId ->
            execute(
                "INSERT INTO events.event (venue_id, title, slug, event_date, source_id) " +
                    "SELECT id, 'Night', 'night-$index', DATE '2026-12-21', '$sourceId' FROM events.venue"
            )
        }
    }

    @BeforeEach
    fun clear() {
        execute("DELETE FROM accounts.follow")
        execute("DELETE FROM events.artist")
        artist("robert-owens", "Robert Owens")
        bill("robert-owens", CHRISTMAS, 0)
    }

    @AfterAll
    fun stop() {
        connection.close()
        postgres.stop()
    }

    @Test
    fun `the act takes the place of the row that carried the note, and the row goes`() {
        artist(OLD, "Ricardo Rodriguez all nite long")
        artist(ACT, "Ricardo Rodriguez")
        bill(ACT, OTHER_NIGHT, 0)
        bill(OLD, CHRISTMAS, 2, onFloor = true)

        run()

        lineup(CHRISTMAS) shouldContainExactly listOf("robert-owens|0|HEADLINER|||||", "$ACT|2|DJ|MAIN|22:00|23:00|1|B2B")
        lineup(OTHER_NIGHT) shouldContainExactly listOf("$ACT|0|HEADLINER|||||")
        artistsNamed("Ricardo") shouldContainExactly listOf("$ACT|Ricardo Rodriguez")
    }

    @Test
    fun `the act is created where only the row with the note exists`() {
        artist(OLD, "Ricardo Rodriguez all nite long")
        bill(OLD, CHRISTMAS, 2)

        run()

        lineup(CHRISTMAS) shouldContainExactly listOf("robert-owens|0|HEADLINER|||||", "$ACT|2|HEADLINER|||||")
        artistsNamed("Ricardo") shouldContainExactly listOf("$ACT|Ricardo Rodriguez")
    }

    @Test
    fun `a night that bills the act already keeps that link`() {
        artist(OLD, "Ricardo Rodriguez all nite long")
        artist(ACT, "Ricardo Rodriguez")
        bill(ACT, CHRISTMAS, 1)
        bill(OLD, CHRISTMAS, 2, onFloor = true)

        run()

        lineup(CHRISTMAS) shouldContainExactly listOf("robert-owens|0|HEADLINER|||||", "$ACT|1|HEADLINER|||||")
        artistsNamed("Ricardo") shouldContainExactly listOf("$ACT|Ricardo Rodriguez")
    }

    @Test
    fun `a follower follows the act`() {
        artist(OLD, "Ricardo Rodriguez all nite long")
        artist(ACT, "Ricardo Rodriguez")
        bill(OLD, CHRISTMAS, 2)
        execute("INSERT INTO accounts.follow (account_id, kind, entity_id) SELECT '$ACCOUNT'::uuid, 'artist', id FROM events.artist WHERE slug = '$OLD'")

        run()

        rows(connection, "SELECT a.slug FROM accounts.follow f JOIN events.artist a ON a.id = f.entity_id") { it.getString(1) } shouldContainExactly
            listOf(ACT)
    }

    @Test
    fun `a row another source bills too stays with that billing`() {
        artist(OLD, "Ricardo Rodriguez all nite long")
        bill(OLD, CHRISTMAS, 2)
        bill(OLD, OTHER_SOURCE, 0)

        run()

        lineup(CHRISTMAS) shouldContainExactly listOf("robert-owens|0|HEADLINER|||||", "$ACT|2|HEADLINER|||||")
        lineup(OTHER_SOURCE) shouldContainExactly listOf("$OLD|0|HEADLINER|||||")
    }

    @Test
    fun `it changes nothing where the row is absent, and a second run changes nothing`() {
        run()
        artistsNamed("Ricardo").shouldBeEmpty()

        artist(OLD, "Ricardo Rodriguez all nite long")
        bill(OLD, CHRISTMAS, 2, onFloor = true)
        run()
        val before = snapshot()
        run()
        snapshot() shouldContainExactly before
    }

    @Test
    fun `the slugs in the file are the ones the names take, and the prefix is the source's`() {
        val (oldSlug, prefix, slug, name) =
            QUOTED
                .findAll(migration.substringAfter("INSERT INTO replacement ").substringBefore(";"))
                .map { it.groupValues[1] }
                .toList()
        SlugGenerator.slugify("Ricardo Rodriguez all nite long") shouldBe oldSlug
        prefix shouldBe EventSource.KITKATCLUB.sourceIdPrefix
        stripArtistSuffix("Ricardo Rodriguez all nite long") shouldBe name
        artistSlugFor(name) shouldBe slug
    }

    private fun artist(
        slug: String,
        name: String
    ) = execute("INSERT INTO events.artist (name, slug) VALUES ('$name', '$slug')")

    private fun bill(
        artistSlug: String,
        sourceId: String,
        order: Int,
        onFloor: Boolean = false
    ) {
        val placed =
            if (onFloor) {
                "'DJ', 'MAIN', TIMESTAMPTZ '2026-12-21 22:00Z', TIMESTAMPTZ '2026-12-21 23:00Z', 1, 'B2B'"
            } else {
                "'HEADLINER', NULL, NULL, NULL, NULL, NULL"
            }
        execute(
            "INSERT INTO events.event_artist (event_id, artist_id, billing_order, title_derived, role, stage, set_start, set_end, slot, slot_join) " +
                "SELECT e.id, a.id, $order, FALSE, $placed FROM events.event e, events.artist a " +
                "WHERE e.source_id = '$sourceId' AND a.slug = '$artistSlug'"
        )
    }

    private fun execute(sql: String) {
        connection.createStatement().use { it.execute(sql) }
    }

    /** The migration's statements in one transaction, as Flyway runs them: its temporary tables drop on commit. */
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
            "SELECT concat_ws('|', a.slug, ea.billing_order, ea.role, coalesce(ea.stage, ''), " +
                "$START_UTC, $END_UTC, coalesce(ea.slot::text, ''), coalesce(ea.slot_join, '')) FROM events.event_artist ea " +
                "JOIN events.artist a ON a.id = ea.artist_id JOIN events.event e ON e.id = ea.event_id " +
                "WHERE e.source_id = '$sourceId' ORDER BY ea.billing_order"
        ) { it.getString(1) }

    private fun artistsNamed(start: String): List<String> =
        rows(connection, "SELECT concat(slug, '|', name) FROM events.artist WHERE name LIKE '$start%' ORDER BY slug") { it.getString(1) }

    /** Every artist, link and follow, as text. */
    private fun snapshot(): List<String> =
        rows(
            connection,
            "SELECT line FROM (SELECT 'artist ' || a::text AS line FROM events.artist a " +
                "UNION ALL SELECT 'link ' || ea::text FROM events.event_artist ea " +
                "UNION ALL SELECT 'follow ' || f::text FROM accounts.follow f) all_rows ORDER BY line"
        ) { it.getString(1) }

    private companion object {
        const val OLD = "ricardo-rodriguez-all-nite-long"
        const val ACT = "ricardo-rodriguez"
        const val CHRISTMAS = "kitkatclub:49"
        const val OTHER_NIGHT = "kitkatclub:1"
        const val OTHER_SOURCE = "fitzroy:2026-12-21-night"
        const val ACCOUNT = "00000000-0000-0000-0000-000000000001"
        const val START_UTC = "coalesce(to_char(ea.set_start AT TIME ZONE 'UTC', 'HH24:MI'), '')"
        const val END_UTC = "coalesce(to_char(ea.set_end AT TIME ZONE 'UTC', 'HH24:MI'), '')"
        val QUOTED = Regex("""'([^']*)'""")
    }
}
