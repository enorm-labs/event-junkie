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
 * Runs V365 against the rows of the /artist-cleanup run of 2026-12-17, then again where the rows are absent and where
 * another source bills them too. Every slug in the file is checked against the slug an import gives the name.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class RepairArtistCleanupDecember17MigrationTest {
    private val postgres = PostgreSQLContainer(POSTGRES_TEST_IMAGE)
    private lateinit var connection: Connection
    private val migration = requireNotNull(javaClass.getResource("/db/migration/V365__repair_artist_cleanup_2026_12_17.sql")).readText()

    @BeforeAll
    fun migrateAndPlant() {
        postgres.start()
        flyway(postgres, "363").migrate()
        connection = connect(postgres)
        execute("INSERT INTO events.venue (name, slug) VALUES ('Fixture', 'fixture')")
        EVENTS.forEachIndexed { index, sourceId ->
            execute(
                "INSERT INTO events.event (venue_id, title, slug, event_date, source_id) " +
                    "SELECT id, 'Night', 'night-$index', DATE '2026-12-17', '$sourceId' FROM events.venue"
            )
        }
        execute("INSERT INTO accounts.account (id, email, locale) VALUES ('$ACCOUNT', 'one@example.de', 'de')")
        plant()
        SURVIVORS.forEach { (name, slug) -> execute("INSERT INTO events.artist (name, slug) VALUES ('${sql(name)}', '$slug')") }
        execute("UPDATE events.artist SET instagram_url = 'https://www.instagram.com/plattenpia/' WHERE slug = 'plattenpia'")
        billPlanted()
        bill("morris-fitch", WEISSE_HASE, PLACE + 1)
        bill("boris", GOLDEN_GATE, 0)
        bill("boris", BINUU, 0)
        bill("kj-11", OTHER_NIGHT, 0)
        execute(
            "INSERT INTO accounts.follow (account_id, kind, entity_id) " +
                "SELECT '$ACCOUNT'::uuid, 'artist', id FROM events.artist WHERE slug = 'schmolli'"
        )
        flyway(postgres, "365").migrate()
    }

    @AfterAll
    fun stop() {
        connection.close()
        postgres.stop()
    }

    @Test
    fun `each act takes the place of the row that carried more than its name`() {
        lineup(KITKAT) shouldContainExactly listOf("kj-11|4|EXTRA|2")
        lineup(LINDENPARK) shouldContainExactly listOf("anke-hachfeld|4|EXTRA|2")
        artistSlugs("kj-11-knallspiel-belgium", "anke-hachfeld-mila-mar", "andy-panthen-lopez-pt-shanai").shouldBeEmpty()
        rows(connection, "SELECT name FROM events.artist WHERE slug = 'kj-11'") { it.getString(1) } shouldContainExactly listOf("KJ.11")
    }

    @Test
    fun `the two DJs on one line take two places, and the act after them moves down`() {
        lineup(WEISSE_HASE) shouldContainExactly listOf("andy-panthen-lopez|4|EXTRA|2", "shanai|5|EXTRA|2", "morris-fitch|6||")
    }

    @Test
    fun `Golden Gate's Boris moves to a row of its own and the band keeps boris`() {
        lineup(GOLDEN_GATE) shouldContainExactly listOf("boris-golden-gate|0||")
        lineup(BINUU) shouldContainExactly listOf("boris|0||")
    }

    @Test
    fun `each loser's link, profile link and slug go to its survivor`() {
        MERGES.forEach { (loser, _, survivor) ->
            withClue(loser) {
                lineup("manual:merge-$loser") shouldContainExactly listOf("$survivor|4|EXTRA|2")
                aliases(loser) shouldContainExactly listOf(survivor)
            }
        }
        artistSlugs(*MERGES.map { it.first }.toTypedArray()).shouldBeEmpty()
        rows(connection, "SELECT name FROM events.artist WHERE slug = 'dj-little-a'") { it.getString(1) } shouldContainExactly listOf("DJ Little A")
        rows(connection, "SELECT instagram_url FROM events.artist WHERE slug = 'platten-pia'") { it.getString(1) } shouldContainExactly
            listOf("https://www.instagram.com/plattenpia/")
    }

    @Test
    fun `a follower follows the act its row became`() {
        rows(
            connection,
            "SELECT a.slug FROM accounts.follow f JOIN events.artist a ON a.id = f.entity_id WHERE f.kind = 'artist' ORDER BY a.slug"
        ) { it.getString(1) } shouldContainExactly listOf("dj-schmolli")
    }

    @Test
    fun `every slug in the file is the one its name takes, and every prefix is a source's`() {
        val prefixes = EventSource.entries.map { it.sourceIdPrefix }.toSet()
        tuples("replacement") shouldHaveSize REPLACED.size + 1
        tuples("artist_merge") shouldHaveSize MERGES.size
        assertSoftly {
            tuples("replacement").forEach { (oldSlug, prefix, slug, name) ->
                withClue(oldSlug) {
                    (prefix in prefixes) shouldBe true
                    artistSlugFor(name) shouldBe slug
                }
            }
            REPLACED.forEach { (slug, name) -> withClue(name) { SlugGenerator.slugify(name) shouldBe slug } }
            artistSlugFor("Boris", GOLDEN_GATE) shouldBe "boris-golden-gate"
            artistSlugFor("KJ.11 (Knallspiel Belgium)", KITKAT) shouldBe "kj-11"
            artistSlugFor("ANKE HACHFELD (Mila Mar)", LINDENPARK) shouldBe "anke-hachfeld"
            tuples("artist_merge").forEach { (loser, loserName, survivor) ->
                withClue(loserName) {
                    SlugGenerator.slugify(loserName) shouldBe loser
                    artistSlugFor(loserName) shouldBe survivor
                }
            }
        }
    }

    @Test
    fun `a row another source bills too stays with that billing`() {
        plant()
        val kept = REPLACED.map { it.first }
        kept.forEach { bill(it, OTHER_NIGHT, 5) }
        billPlanted()
        try {
            rerun()
            artistSlugs(*kept.toTypedArray()) shouldHaveSize kept.size
            lineup(OTHER_NIGHT) shouldHaveSize kept.size + 1
        } finally {
            execute("DELETE FROM events.artist WHERE slug IN (${kept.joinToString { "'$it'" }})")
            // The rerun split the pair again and moved the acts after its first place down once more.
            listOf("shanai" to PLACE + 1, "morris-fitch" to PLACE + 2).forEach { (slug, order) ->
                execute("UPDATE events.event_artist SET billing_order = $order WHERE artist_id = (SELECT id FROM events.artist WHERE slug = '$slug')")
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
        (REPLACED + MERGES.map { it.first to it.second } + ("morris-fitch" to "Morris Fitch")).forEach { (slug, name) ->
            execute("INSERT INTO events.artist (name, slug) VALUES ('${sql(name)}', '$slug') ON CONFLICT (slug) DO NOTHING")
        }
    }

    /** Each planted row on the night of its own source, as the fifth act of the floor `EXTRA` in b2b slot 2. */
    private fun billPlanted() {
        bill(REPLACED[0].first, KITKAT, PLACE, onFloor = true)
        bill(REPLACED[1].first, LINDENPARK, PLACE, onFloor = true)
        bill(REPLACED[2].first, WEISSE_HASE, PLACE, onFloor = true)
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
        const val KITKAT = "kitkatclub:55"
        const val LINDENPARK = "lindenpark:goethes-erben-anke-hachfeld-mila-mar-dystopie-frisst-empathie-part-v"
        const val WEISSE_HASE = "der_weisse_hase:2026-12-19-pornoparty-the-final-i-nico-brix-birthday"
        const val GOLDEN_GATE = "golden_gate:2026-12-18-creme-club-afterhour"
        const val BINUU = "binuu:9z36ofmneqyjg8f"
        const val OTHER_NIGHT = "fitzroy:2026-12-17-night"
        const val ACCOUNT = "00000000-0000-0000-0000-000000000001"
        const val PLACE = 4

        /** A field in single quotes, a doubled quote inside it included. */
        val QUOTED = Regex("""'((?:[^']|'')*)'""")

        /** Old slug to old name. */
        val REPLACED =
            listOf(
                "kj-11-knallspiel-belgium" to "KJ.11 (Knallspiel Belgium)",
                "anke-hachfeld-mila-mar" to "Anke Hachfeld (Mila Mar)",
                "andy-panthen-lopez-pt-shanai" to "Andy Panthen Lopez (Pt) & Shanai"
            )

        /** Loser slug, loser name, survivor slug. */
        val MERGES =
            listOf(
                Triple("dean-is-home", "Dean is Home", "deanishome"),
                Triple("trust-the-girl", "Trust The Girl", "dj-trust-the-girl"),
                Triple("plattenpia", "Plattenpia", "platten-pia"),
                Triple("little-a", "Little A", "dj-little-a"),
                Triple("djoy", "Djoy", "d-joy"),
                Triple("schmolli", "Schmolli", "dj-schmolli")
            )

        val SURVIVORS =
            listOf(
                "DEANisHOME" to "deanishome",
                "DJ Trust.The.Girl" to "dj-trust-the-girl",
                "Platten Pia" to "platten-pia",
                "DJ little a" to "dj-little-a",
                "D'Joy" to "d-joy",
                "DJ Schmolli" to "dj-schmolli",
                "Boris" to "boris",
                "KJ.11" to "kj-11"
            )

        val EVENTS =
            listOf(KITKAT, LINDENPARK, WEISSE_HASE, GOLDEN_GATE, BINUU, OTHER_NIGHT) +
                MERGES.map { "manual:merge-${it.first}" }
    }
}
