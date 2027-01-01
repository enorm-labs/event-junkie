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
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.testcontainers.postgresql.PostgreSQLContainer
import java.sql.Connection

/**
 * Runs V415 against the split and the five merges of the /artist-cleanup run of 2027-01-01, then again where a guarded
 * loser is billed by a second venue and where the rows are absent. Every slug in the file is checked against the slug an
 * import gives the name.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class RepairArtistCleanupJanuary1MigrationTest {
    private val postgres = PostgreSQLContainer(POSTGRES_TEST_IMAGE)
    private lateinit var connection: Connection
    private val migration = requireNotNull(javaClass.getResource("/db/migration/V415__repair_artist_cleanup_2027_01_01.sql")).readText()

    @BeforeAll
    fun migrateAndPlant() {
        postgres.start()
        flyway(postgres, "414").migrate()
        connection = connect(postgres)
        execute("INSERT INTO events.venue (name, slug) VALUES ('Fixture', 'fixture')")
        (MERGES.map { it.sourceId } + OTHER_NIGHT + FUSED_NIGHT).forEachIndexed { index, sourceId ->
            execute(
                "INSERT INTO events.event (venue_id, title, slug, event_date, source_id) " +
                    "SELECT id, 'Night', 'night-$index', DATE '2027-01-02', '$sourceId' FROM events.venue"
            )
        }
        execute("INSERT INTO accounts.account (id, email, locale) VALUES ('$ACCOUNT', 'one@example.de', 'de')")
        MERGES.forEach { execute("INSERT INTO events.artist (name, slug) VALUES ('${it.survivorName}', '${it.survivor}')") }
        plantLosers()
        execute("UPDATE events.artist SET instagram_url = 'https://www.instagram.com/namesake/' WHERE slug IN ('bensh', 'zugzwang')")
        execute(
            "INSERT INTO accounts.follow (account_id, kind, entity_id) " +
                "SELECT '$ACCOUNT'::uuid, 'artist', id FROM events.artist WHERE slug = 'future-moon'"
        )
        execute("INSERT INTO events.artist (name, slug) VALUES ('Chaos Techno.Berlin Willma Bass', '$FUSED'), ('Puk', 'puk')")
        bill(FUSED, FUSED_NIGHT, 0, onFloor = true)
        bill("puk", FUSED_NIGHT, 1)
        flyway(postgres, "415").migrate()
    }

    @AfterAll
    fun stop() {
        connection.close()
        postgres.stop()
    }

    @Test
    fun `the fused line becomes two acts in its place and the next act moves down`() {
        lineup(FUSED_NIGHT) shouldContainExactly listOf("chaos-techno-berlin|0|EXTRA|2", "willma-bass|1|EXTRA|2", "puk|2||")
        artistSlugs(FUSED).shouldBeEmpty()
    }

    @Test
    fun `each loser's link goes to its survivor, and only an unguarded slug becomes an alias`() {
        MERGES.forEach { merge ->
            withClue(merge.loser) {
                lineup(merge.sourceId) shouldContainExactly listOf("${merge.survivor}|4|EXTRA|2")
                aliases(merge.loser) shouldContainExactly if (merge.prefix == null) listOf(merge.survivor) else emptyList()
            }
        }
        artistSlugs(*MERGES.map { it.loser }.toTypedArray()).shouldBeEmpty()
    }

    @Test
    fun `no namesake's link moves, the DJs take their own accounts, and a follower moves`() {
        rows(
            connection,
            "SELECT concat(slug, ' ', instagram_url, ' ', website_url) FROM events.artist WHERE instagram_url IS NOT NULL ORDER BY slug"
        ) { it.getString(1) } shouldContainExactly
            listOf(
                "dj-bensh https://www.instagram.com/dj_bensh/ http://www.djbensh.com/",
                "dj-zugzwang https://www.instagram.com/dj.zugzwang/ "
            )
        rows(
            connection,
            "SELECT a.slug FROM accounts.follow f JOIN events.artist a ON a.id = f.entity_id WHERE f.kind = 'artist'"
        ) { it.getString(1) } shouldContainExactly listOf("futuremoon")
    }

    @Test
    fun `a guarded loser another venue bills too stays`() {
        val guarded = MERGES.filter { it.prefix != null }
        plantLosers()
        guarded.forEach { bill(it.loser, OTHER_NIGHT, 5) }
        try {
            rerun()
            artistSlugs(*guarded.map { it.loser }.toTypedArray()) shouldContainExactly guarded.map { it.loser }.sorted()
            lineup(OTHER_NIGHT) shouldContainExactly guarded.map { "${it.loser}|5||" }.sorted()
        } finally {
            execute("DELETE FROM events.artist WHERE slug IN (${MERGES.joinToString { "'${it.loser}'" }})")
        }
    }

    @Test
    fun `every slug in the file is the one its name takes, and an import sends the loser's spelling to the survivor`() {
        val prefixes = EventSource.entries.map { it.sourceIdPrefix }.toSet()
        tuples("artist_merge") shouldContainExactly MERGES.map { listOfNotNull(it.loser, it.loserName, it.survivor, it.prefix) }
        assertSoftly {
            MERGES.forEach { merge ->
                withClue(merge.loserName) {
                    SlugGenerator.slugify(merge.loserName) shouldBe merge.loser
                    artistSlugFor(merge.survivorName) shouldBe merge.survivor
                    if (merge.prefix == null) {
                        artistSlugFor(merge.loserName) shouldBe merge.survivor
                    } else {
                        artistSlugFor(merge.loserName) shouldBe merge.loser
                        (merge.prefix in prefixes) shouldBe true
                        merge.sourceId.startsWith(merge.prefix) shouldBe true
                    }
                }
            }
            tuples("replacement").forEach { (oldSlug, prefix, slug, name) ->
                withClue(name) {
                    oldSlug shouldBe FUSED
                    (prefix in prefixes) shouldBe true
                    artistSlugFor(name) shouldBe slug
                }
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

    /** Each loser on the night of its own source, as the fifth act of the floor `EXTRA` in b2b slot 2. */
    private fun plantLosers() {
        MERGES.forEach { merge ->
            execute("INSERT INTO events.artist (name, slug) VALUES ('${merge.loserName}', '${merge.loser}') ON CONFLICT (slug) DO NOTHING")
            bill(merge.loser, merge.sourceId, PLACE, onFloor = true)
        }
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

    /** The value rows of [table] in the file, each as its quoted fields; a `NULL` prefix is left out. */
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

    private data class Merge(
        val loser: String,
        val loserName: String,
        val survivor: String,
        val survivorName: String,
        val prefix: String?,
        val sourceId: String
    )

    private companion object {
        const val FUSED = "chaos-techno-berlin-willma-bass"
        const val FUSED_NIGHT = "der_weisse_hase:2026-12-31-nye-in-27-rave-the-rabbit"
        const val OTHER_NIGHT = "fitzroy:2027-01-02-night"
        const val ACCOUNT = "00000000-0000-0000-0000-000000000001"
        const val PLACE = 4

        /** A field in single quotes, a doubled quote inside it included. */
        val QUOTED = Regex("""'((?:[^']|'')*)'""")

        val MERGES =
            listOf(
                Merge("the-time-rag-department", "The Time Rag Department", "time-rag-department", "Time Rag Department", null, "manual:merge-rag"),
                Merge("future-moon", "Future Moon", "futuremoon", "Futuremoon", null, "manual:merge-moon"),
                Merge("bensh", "BENSH", "dj-bensh", "DJ Bensh", "frannz:", "frannz:10171"),
                Merge("zugzwang", "Zugzwang", "dj-zugzwang", "DJ Zugzwang", "ritter_butzke:", "ritter_butzke:050227"),
                Merge("blow-up", "Blow-Up", "dj-blow-up", "DJ Blow-Up", "soulcat:", "soulcat:2027-01-07-dj-blow-up")
            )
    }
}
