package de.norm.events.artist

import de.norm.events.POSTGRES_TEST_IMAGE
import de.norm.events.connect
import de.norm.events.flyway
import de.norm.events.rows
import de.norm.events.scraper.EventSource
import de.norm.events.slug.SlugGenerator
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldStartWith
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.testcontainers.postgresql.PostgreSQLContainer
import java.sql.Connection

/** Runs V382 against the Hafenbar nights whose DJ line was misread, and where the nights or the rows are absent. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class RepairHafenbarDjLineMigrationTest {
    private val postgres = PostgreSQLContainer(POSTGRES_TEST_IMAGE)
    private lateinit var connection: Connection
    private val migration = requireNotNull(javaClass.getResource("/db/migration/V382__repair_hafenbar_dj_line_mit.sql")).readText()

    @BeforeAll
    fun migrate() {
        postgres.start()
        flyway(postgres, "382").migrate()
        connection = connect(postgres)
        execute("INSERT INTO events.venue (name, slug) VALUES ('Fixture', 'fixture')")
        execute("INSERT INTO accounts.account (id, email, locale) VALUES ('$ACCOUNT', 'one@example.de', 'de')")
    }

    @BeforeEach
    fun clear() {
        execute("DELETE FROM accounts.follow")
        execute("DELETE FROM events.event")
        execute("DELETE FROM events.artist")
    }

    @AfterAll
    fun stop() {
        connection.close()
        postgres.stop()
    }

    @Test
    fun `the misread row's link moves to the act with its place, and the row goes`() {
        night(CHRISTMAS)
        artist(OLD, "DJ Upek mit einem")
        artist(UPEK, "DJ U.P.E.K")
        artist("dj-flow", "DJ Flow")
        bill("dj-flow", CHRISTMAS, 0)
        bill(OLD, CHRISTMAS, 1, onFloor = true)

        run()

        lineup(CHRISTMAS) shouldContainExactly listOf("dj-flow|0|DJ|||||", "$UPEK|1|DJ|MAIN|22:00|23:00|1|B2B")
        artists() shouldContainExactly listOf("dj-flow|DJ Flow", "$UPEK|DJ U.P.E.K")
    }

    @Test
    fun `the act is created where only the misread row exists, and its follower follows the act`() {
        night(CHRISTMAS)
        artist(OLD, "DJ Upek mit einem")
        bill(OLD, CHRISTMAS, 0)
        execute("INSERT INTO accounts.follow (account_id, kind, entity_id) SELECT '$ACCOUNT'::uuid, 'artist', id FROM events.artist")

        run()

        lineup(CHRISTMAS) shouldContainExactly listOf("$UPEK|0|DJ|||||")
        artists() shouldContainExactly listOf("$UPEK|DJ U.P.E.K")
        rows(connection, "SELECT a.slug FROM accounts.follow f JOIN events.artist a ON a.id = f.entity_id") { it.getString(1) } shouldContainExactly
            listOf(UPEK)
    }

    @Test
    fun `a misread row that another source bills stays with that billing`() {
        night(CHRISTMAS)
        night(OTHER_SOURCE)
        artist(OLD, "DJ Upek mit einem")
        bill(OLD, CHRISTMAS, 0)
        bill(OLD, OTHER_SOURCE, 0)

        run()

        lineup(CHRISTMAS) shouldContainExactly listOf("$UPEK|0|DJ|||||")
        lineup(OTHER_SOURCE) shouldContainExactly listOf("$OLD|0|DJ|||||")
    }

    @Test
    fun `each of the five nights takes its lost act before the stored one`() {
        storeFiveNights()

        run()

        lineup(OCTOBER_23) shouldContainExactly listOf("$UPEK|0|DJ|||||", "dj-nachtpilot|1|DJ|||||")
        lineup(OCTOBER_30) shouldContainExactly listOf("$UPEK|0|DJ|||||", "dj-punyesh|1|DJ|||||")
        lineup(NOVEMBER_6) shouldContainExactly listOf("dj-punyesh|0|DJ|||||", "dj-haukepauke|1|DJ|||||")
        lineup(DECEMBER_5) shouldContainExactly listOf("dj-nicman|0|DJ|||||", "dj-flow|1|DJ|||||")
        lineup(DECEMBER_18) shouldContainExactly listOf("dj-ane-fanta-maria|0|DJ|||||", "dj-haukepauke|1|DJ|||||")
        artists() shouldContainExactly
            listOf(
                "dj-ane-fanta-maria|DJ’ane Fanta Maria",
                "dj-flow|DJ Flow",
                "dj-haukepauke|DJ HaukePauke",
                "dj-nachtpilot|DJ Nachtpilot",
                "dj-nicman|DJ Nicmän",
                "dj-punyesh|DJ Punyesh",
                "$UPEK|DJ U.P.E.K"
            )
    }

    @Test
    fun `a night that bills the act already keeps its line-up`() {
        night(OCTOBER_23)
        artist("dj-nachtpilot", "DJ Nachtpilot")
        artist(UPEK, "DJ U.P.E.K")
        bill("dj-nachtpilot", OCTOBER_23, 0)
        bill(UPEK, OCTOBER_23, 1)

        run()

        lineup(OCTOBER_23) shouldContainExactly listOf("dj-nachtpilot|0|DJ|||||", "$UPEK|1|DJ|||||")
    }

    @Test
    fun `it creates nothing in a database without the nights`() {
        run()

        artists().shouldBeEmpty()
    }

    @Test
    fun `a second run changes nothing`() {
        storeFiveNights()
        night(CHRISTMAS)
        artist(OLD, "DJ Upek mit einem")
        bill(OLD, CHRISTMAS, 0)
        run()
        val before = snapshot()

        run()

        snapshot() shouldContainExactly before
    }

    @Test
    fun `the names and slugs in the file are the ones the importer writes`() {
        val prefix = EventSource.HAFENBAR.sourceIdPrefix
        quotedRows("INSERT INTO replacement ") shouldContainExactly listOf(listOf(OLD, prefix, UPEK, canonicalArtistName("DJ UPEK")))
        SlugGenerator.slugify("DJ Upek mit einem") shouldBe OLD

        val lost = quotedRows("INSERT INTO lost_act ")
        lost shouldHaveSize 5
        lost.forEach { (sourceId, slug, name) ->
            sourceId shouldStartWith prefix
            canonicalArtistName(name) shouldBe name
            artistSlugFor(name, sourceId) shouldBe slug
        }
        lost.map { it[2] } shouldContainExactly
            listOf("DJ U.P.E.K", "DJ U.P.E.K", "DJ PUNYESH", "DJ NICMÄN", "DJ’ane Fanta Maria").map(::canonicalArtistName)
    }

    private fun quotedRows(statement: String): List<List<String>> =
        migration
            .substringAfter(statement)
            .substringAfter("VALUES")
            .substringBefore(";")
            .lines()
            .map { line -> QUOTED.findAll(line).map { it.groupValues[1] }.toList() }
            .filter { it.isNotEmpty() }

    /** The five nights as production stored them on 2026-12-21, each with its second DJ alone. */
    private fun storeFiveNights() {
        artist("dj-nachtpilot", "DJ Nachtpilot")
        artist("dj-punyesh", "DJ Punyesh")
        artist("dj-haukepauke", "DJ HaukePauke")
        artist("dj-flow", "DJ Flow")
        mapOf(
            OCTOBER_23 to "dj-nachtpilot",
            OCTOBER_30 to "dj-punyesh",
            NOVEMBER_6 to "dj-haukepauke",
            DECEMBER_5 to "dj-flow",
            DECEMBER_18 to "dj-haukepauke"
        ).forEach { (sourceId, slug) ->
            night(sourceId)
            bill(slug, sourceId, 0)
        }
    }

    private fun night(sourceId: String) =
        execute(
            "INSERT INTO events.event (venue_id, title, slug, event_date, source_id) " +
                "SELECT id, 'Night', '${SlugGenerator.slugify(sourceId)}', DATE '2026-12-18', '$sourceId' FROM events.venue"
        )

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
                "'MAIN', TIMESTAMPTZ '2026-12-26 22:00Z', TIMESTAMPTZ '2026-12-26 23:00Z', 1, 'B2B'"
            } else {
                "NULL, NULL, NULL, NULL, NULL"
            }
        execute(
            "INSERT INTO events.event_artist (event_id, artist_id, billing_order, role, stage, set_start, set_end, slot, slot_join) " +
                "SELECT e.id, a.id, $order, 'DJ', $placed FROM events.event e, events.artist a " +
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

    private fun artists(): List<String> = rows(connection, "SELECT concat(slug, '|', name) FROM events.artist ORDER BY slug") { it.getString(1) }

    /** Every artist and link, as text. */
    private fun snapshot(): List<String> =
        rows(
            connection,
            "SELECT line FROM (SELECT 'artist ' || a::text AS line FROM events.artist a " +
                "UNION ALL SELECT 'link ' || ea::text FROM events.event_artist ea) all_rows ORDER BY line"
        ) { it.getString(1) }

    private companion object {
        const val OLD = "dj-upek-mit-einem"
        const val UPEK = "dj-u-p-e-k"
        const val OCTOBER_23 = "hafenbar:schlager-party-berlin-2026-10-23"
        const val OCTOBER_30 = "hafenbar:schlager-party-berlin-2026-10-30"
        const val NOVEMBER_6 = "hafenbar:schlager-party-berlin-2026-11-06"
        const val DECEMBER_5 = "hafenbar:kaptains-club-party-berlin-2026-12-05"
        const val DECEMBER_18 = "hafenbar:schlager-party-berlin-2026-12-18"
        const val CHRISTMAS = "hafenbar:schlager-party-berlin-2026-12-26"
        const val OTHER_SOURCE = "fitzroy:2026-12-26-night"
        const val ACCOUNT = "00000000-0000-0000-0000-000000000001"
        const val START_UTC = "coalesce(to_char(ea.set_start AT TIME ZONE 'UTC', 'HH24:MI'), '')"
        const val END_UTC = "coalesce(to_char(ea.set_end AT TIME ZONE 'UTC', 'HH24:MI'), '')"
        val QUOTED = Regex("""'([^']*)'""")
    }
}
