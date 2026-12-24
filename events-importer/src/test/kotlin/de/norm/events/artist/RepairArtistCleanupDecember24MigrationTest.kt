package de.norm.events.artist

import de.norm.events.POSTGRES_TEST_IMAGE
import de.norm.events.connect
import de.norm.events.flyway
import de.norm.events.rows
import de.norm.events.scraper.EventSource
import de.norm.events.slug.SlugGenerator
import io.kotest.assertions.assertSoftly
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.testcontainers.postgresql.PostgreSQLContainer
import java.sql.Connection

/**
 * Runs V391 against the rows of the /artist-cleanup run of 2026-12-24, then again where the rows are absent and where
 * another source bills them too. Every slug in the file is checked against the slug an import gives the name.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class RepairArtistCleanupDecember24MigrationTest {
    private val postgres = PostgreSQLContainer(POSTGRES_TEST_IMAGE)
    private lateinit var connection: Connection
    private val migration = requireNotNull(javaClass.getResource("/db/migration/V391__repair_artist_cleanup_2026_12_24.sql")).readText()

    @BeforeAll
    fun migrateAndPlant() {
        postgres.start()
        flyway(postgres, "389").migrate()
        connection = connect(postgres)
        execute("INSERT INTO events.venue (name, slug) VALUES ('Fixture', 'fixture')")
        EVENTS.forEachIndexed { index, sourceId ->
            execute(
                "INSERT INTO events.event (venue_id, title, slug, event_date, source_id) " +
                    "SELECT id, 'Night', 'night-$index', DATE '2026-12-24', '$sourceId' FROM events.venue"
            )
        }
        execute("INSERT INTO accounts.account (id, email, locale) VALUES ('$ACCOUNT', 'one@example.de', 'de')")
        plant()
        SURVIVORS.forEach { (name, slug) -> execute("INSERT INTO events.artist (name, slug) VALUES ('${sql(name)}', '$slug')") }
        execute(
            "UPDATE events.artist SET discogs_url = 'https://www.discogs.com/artist/1', discogs_id = 1, discogs_match = 'EXACT' " +
                "WHERE slug = 'peeling-flesh'"
        )
        execute("UPDATE events.artist SET instagram_url = 'https://www.instagram.com/someone/' WHERE slug = 'zickekuh'")
        billPlanted()
        bill("kitty-solaris", WEISSE_HASE, PLACE + 1)
        execute(
            "INSERT INTO accounts.follow (account_id, kind, entity_id) " +
                "SELECT '$ACCOUNT'::uuid, 'artist', id FROM events.artist WHERE slug = 'sundara'"
        )
        flyway(postgres, "391").migrate()
    }

    @AfterAll
    fun stop() {
        connection.close()
        postgres.stop()
    }

    @Test
    fun `a row that is not an act goes`() {
        artistSlugs(*DROPPED.map { it.first }.toTypedArray()).shouldBeEmpty()
        lineup(RICHTEN25).shouldBeEmpty()
        lineup(KATER).shouldBeEmpty()
    }

    @Test
    fun `each act takes the place of the row that carried more than its name`() {
        lineup(LOKSCHUPPEN) shouldContainExactly listOf("marcie|4|EXTRA|2")
        lineup(WEISSE_HASE) shouldContainExactly listOf("chaos-techno-berlin|4|EXTRA|2", "willma-bass|5|EXTRA|2", "kitty-solaris|6||")
        artistSlugs(*REPLACED.map { it.first }.toTypedArray()).shouldBeEmpty()
    }

    @Test
    fun `each loser's link, Discogs match and slug go to its survivor`() {
        MERGES.forEach { (loser, _, survivor) ->
            withClue(loser) {
                lineup("manual:merge-$loser") shouldContainExactly listOf("$survivor|4|EXTRA|2")
                aliases(loser) shouldContainExactly listOf(survivor)
            }
        }
        artistSlugs(*MERGES.map { it.first }.toTypedArray()).shouldBeEmpty()
        rows(connection, "SELECT concat(discogs_id, '|', discogs_match, '|', discogs_url) FROM events.artist WHERE slug = 'peelingflesh'") {
            it.getString(1)
        } shouldContainExactly listOf("1|EXACT|https://www.discogs.com/artist/1")
    }

    @Test
    fun `each survivor takes its Instagram account, and a link already stored stays`() {
        rows(connection, "SELECT concat(slug, ' ', instagram_url) FROM events.artist WHERE instagram_url IS NOT NULL ORDER BY slug") {
            it.getString(1)
        } shouldContainExactly
            listOf(
                "bow-tanic https://www.instagram.com/bowtanic/",
                "dj-deenoeree https://www.instagram.com/dj_deenoeree/",
                "dj-fucks-himself https://www.instagram.com/djfuckshimself/",
                "peelingflesh https://www.instagram.com/peelingfleshok/",
                "sun-dara https://www.instagram.com/sundara.official_/",
                "zickekuh https://www.instagram.com/someone/"
            )
    }

    @Test
    fun `a follower follows the act its row became`() {
        rows(
            connection,
            "SELECT a.slug FROM accounts.follow f JOIN events.artist a ON a.id = f.entity_id WHERE f.kind = 'artist' ORDER BY a.slug"
        ) { it.getString(1) } shouldContainExactly listOf("sun-dara")
    }

    @Test
    fun `every slug in the file is the one its name takes, and every prefix is a source's`() {
        val prefixes = EventSource.entries.map { it.sourceIdPrefix }.toSet() + "manual:"
        tuples("replacement") shouldHaveSize REPLACED.size + 1
        tuples("artist_merge") shouldHaveSize MERGES.size
        assertSoftly {
            tuples("replacement").forEach { (oldSlug, prefix, slug, name) ->
                withClue(oldSlug) {
                    (prefix in prefixes) shouldBe true
                    artistSlugFor(name) shouldBe slug
                }
            }
            (REPLACED + DROPPED.map { it.first to it.second }).forEach { (slug, name) -> withClue(name) { SlugGenerator.slugify(name) shouldBe slug } }
            DROPPED.forEach { (_, _, prefix) -> (prefix in prefixes) shouldBe true }
            tuples("artist_merge").forEach { (loser, loserName, survivor) ->
                withClue(loserName) {
                    SlugGenerator.slugify(loserName) shouldBe loser
                    artistSlugFor(loserName) shouldBe survivor
                }
            }
            SURVIVORS.forEach { (name, slug) -> withClue(name) { artistSlugFor(name) shouldBe slug } }
            tuples("artist_instagram").map { it.first() } shouldContainExactly MERGES.map { it.third }
        }
    }

    @Test
    fun `a row another source bills too stays with that billing`() {
        plant()
        val kept = (REPLACED + DROPPED.map { it.first to it.second }).map { it.first }
        kept.forEach { bill(it, OTHER_NIGHT, 5) }
        billPlanted()
        try {
            rerun()
            artistSlugs(*kept.toTypedArray()) shouldHaveSize kept.size
            lineup(OTHER_NIGHT) shouldHaveSize kept.size
        } finally {
            execute("DELETE FROM events.artist WHERE slug IN (${kept.joinToString { "'$it'" }})")
            // The rerun split the pair again and moved the act after its first place down once more.
            listOf("willma-bass" to PLACE + 1, "kitty-solaris" to PLACE + 2).forEach { (slug, order) ->
                execute(
                    "UPDATE events.event_artist SET billing_order = $order " +
                        "WHERE artist_id = (SELECT id FROM events.artist WHERE slug = '$slug')"
                )
            }
        }
    }

    @Test
    fun `it changes nothing where the rows are absent, and a second run changes nothing`() {
        val before = snapshot()
        rerun()
        rerun()
        snapshot() shouldContainExactly before
    }

    /** Every row the migration acts on, unbilled. */
    private fun plant() {
        (REPLACED + DROPPED.map { it.first to it.second } + MERGES.map { it.first to it.second } + ("kitty-solaris" to "Kitty Solaris"))
            .forEach { (slug, name) ->
                execute("INSERT INTO events.artist (name, slug) VALUES ('${sql(name)}', '$slug') ON CONFLICT (slug) DO NOTHING")
            }
    }

    /** Each planted row on the night of its own source, as the fifth act of the floor `EXTRA` in b2b slot 2. */
    private fun billPlanted() {
        bill(REPLACED[0].first, LOKSCHUPPEN, PLACE, onFloor = true)
        bill(REPLACED[1].first, WEISSE_HASE, PLACE, onFloor = true)
        bill(DROPPED[0].first, RICHTEN25, PLACE)
        bill(DROPPED[1].first, KATER, PLACE)
        MERGES.forEach { (loser, _, _) -> bill(loser, "manual:merge-$loser", PLACE, onFloor = true) }
    }

    private fun bill(
        artistSlug: String,
        sourceId: String,
        order: Int,
        onFloor: Boolean = false
    ) {
        execute(
            "INSERT INTO events.event_artist (event_id, artist_id, billing_order, title_derived, stage, slot, slot_join) " +
                "SELECT e.id, a.id, $order, FALSE, ${if (onFloor) "'EXTRA', 2, 'B2B'" else "NULL, NULL, NULL"} " +
                "FROM events.event e, events.artist a WHERE e.source_id = '$sourceId' AND a.slug = '$artistSlug' " +
                "ON CONFLICT (event_id, artist_id) DO NOTHING"
        )
    }

    private fun execute(sql: String) {
        connection.createStatement().use { it.execute(sql) }
    }

    /** The migration's statements again in one transaction, as Flyway runs them: its temporary tables drop on commit. */
    private fun rerun() {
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

    /** The value rows the file inserts into its temporary [table], each as its quoted fields, a doubled quote undone. */
    private fun tuples(table: String): List<List<String>> =
        migration
            .substringAfter("INSERT INTO $table ")
            .substringBefore(";")
            .lines()
            .drop(1)
            .map { line -> QUOTED.findAll(line).map { it.groupValues[1].replace("''", "'") }.toList() }

    private fun artistSlugs(vararg slugs: String): List<String> =
        rows(connection, "SELECT slug FROM events.artist WHERE slug IN (${slugs.joinToString { "'$it'" }}) ORDER BY slug") { it.getString(1) }

    private fun aliases(slug: String): List<String> =
        rows(
            connection,
            "SELECT a.slug FROM events.artist_slug_alias alias JOIN events.artist a ON a.id = alias.artist_id WHERE alias.slug = '$slug'"
        ) { it.getString(1) }

    private fun lineup(sourceId: String): List<String> =
        rows(
            connection,
            "SELECT concat(a.slug, '|', ea.billing_order, '|', ea.stage, '|', ea.slot) FROM events.event_artist ea " +
                "JOIN events.artist a ON a.id = ea.artist_id JOIN events.event e ON e.id = ea.event_id " +
                "WHERE e.source_id = '$sourceId' ORDER BY ea.billing_order, a.slug"
        ) { it.getString(1) }

    /** Every artist, link, alias and follow, as text. */
    private fun snapshot(): List<String> =
        rows(
            connection,
            "SELECT line FROM (SELECT 'artist ' || a::text AS line FROM events.artist a " +
                "UNION ALL SELECT 'link ' || ea::text FROM events.event_artist ea " +
                "UNION ALL SELECT 'alias ' || s::text FROM events.artist_slug_alias s " +
                "UNION ALL SELECT 'follow ' || f::text FROM accounts.follow f) all_rows ORDER BY line"
        ) { it.getString(1) }

    private fun sql(text: String): String = text.replace("'", "''")

    private companion object {
        const val LOKSCHUPPEN = "manual:lokschuppen-berlin:2026-12-27-candyflip-pres-hardcore-christmas"
        const val WEISSE_HASE = "der_weisse_hase:2026-12-31-nye-in-27-rave-the-rabbit"
        const val RICHTEN25 = "richten25:2026-12-31"
        const val KATER = "kater:1989"
        const val OTHER_NIGHT = "fitzroy:2026-12-24-night"
        const val ACCOUNT = "00000000-0000-0000-0000-000000000001"
        const val PLACE = 4

        /** A field in single quotes, a doubled quote inside it included. */
        val QUOTED = Regex("""'((?:[^']|'')*)'""")

        /** Old slug to old name. */
        val REPLACED =
            listOf(
                "marcie-2" to "Marcie (2)",
                "chaos-techno-berlin-willma-bass" to "Chaos Techno.Berlin Willma Bass"
            )

        /** Slug, name and the source prefix the migration drops it for. */
        val DROPPED =
            listOf(
                Triple("new-year-s-eve-party-rsvp-only", "New Year's Eve Party! RSVP only!", "richten25:"),
                Triple("saturday-night-by-sachsentrance", "Saturday night by Sachsentrance", "kater:"),
                Triple("l-x-s", "L X S", "m_bia:")
            )

        /** Loser slug, loser name, survivor slug. */
        val MERGES =
            listOf(
                Triple("dj-fuckshimself", "DJ Fuckshimself", "dj-fucks-himself"),
                Triple("deenoeree", "DeeNoeRee", "dj-deenoeree"),
                Triple("dj-bow-tanic", "DJ BOW-tanic", "bow-tanic"),
                Triple("sundara", "Sundara", "sun-dara"),
                Triple("zicke-kuh", "Zicke Kuh", "zickekuh"),
                Triple("peeling-flesh", "Peeling Flesh", "peelingflesh")
            )

        val SURVIVORS =
            listOf(
                "DJ Fucks Himself" to "dj-fucks-himself",
                "DJ DeeNoeRee" to "dj-deenoeree",
                "BOW-tanic" to "bow-tanic",
                "Sun Dara" to "sun-dara",
                "Zickekuh" to "zickekuh",
                "PeelingFlesh" to "peelingflesh"
            )

        val EVENTS =
            listOf(LOKSCHUPPEN, WEISSE_HASE, RICHTEN25, KATER, OTHER_NIGHT) +
                MERGES.map { "manual:merge-${it.first}" }
    }
}
