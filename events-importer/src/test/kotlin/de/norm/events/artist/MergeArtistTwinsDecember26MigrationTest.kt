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
 * Runs V392 against the five twins of the /artist-cleanup run for staging of 2026-12-26, then again where a guarded
 * loser is billed by a second venue and where the rows are absent. Every slug in the file is checked against the slug
 * an import gives the name.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class MergeArtistTwinsDecember26MigrationTest {
    private val postgres = PostgreSQLContainer(POSTGRES_TEST_IMAGE)
    private lateinit var connection: Connection
    private val migration = requireNotNull(javaClass.getResource("/db/migration/V392__merge_artist_twins_2026_12_26.sql")).readText()

    @BeforeAll
    fun migrateAndPlant() {
        postgres.start()
        flyway(postgres, "391").migrate()
        connection = connect(postgres)
        execute("INSERT INTO events.venue (name, slug) VALUES ('Fixture', 'fixture')")
        (MERGES.map { it.sourceId } + OTHER_NIGHT).forEachIndexed { index, sourceId ->
            execute(
                "INSERT INTO events.event (venue_id, title, slug, event_date, source_id) " +
                    "SELECT id, 'Night', 'night-$index', DATE '2026-12-26', '$sourceId' FROM events.venue"
            )
        }
        execute("INSERT INTO accounts.account (id, email, locale) VALUES ('$ACCOUNT', 'one@example.de', 'de')")
        MERGES.forEach { execute("INSERT INTO events.artist (name, slug) VALUES ('${it.survivorName}', '${it.survivor}')") }
        plantLosers()
        execute("UPDATE events.artist SET instagram_url = 'https://www.instagram.com/fatlip/' WHERE slug = 'fat-lip'")
        execute(
            "INSERT INTO accounts.follow (account_id, kind, entity_id) " +
                "SELECT '$ACCOUNT'::uuid, 'artist', id FROM events.artist WHERE slug = 'neo-beo'"
        )
        flyway(postgres, "392").migrate()
    }

    @AfterAll
    fun stop() {
        connection.close()
        postgres.stop()
    }

    @Test
    fun `each loser's link and slug go to its survivor`() {
        MERGES.forEach { merge ->
            withClue(merge.loser) {
                lineup(merge.sourceId) shouldContainExactly listOf("${merge.survivor}|4|EXTRA|2")
                aliases(merge.loser) shouldContainExactly listOf(merge.survivor)
            }
        }
        artistSlugs(*MERGES.map { it.loser }.toTypedArray()).shouldBeEmpty()
    }

    @Test
    fun `a survivor takes the loser's profile link and its follower, and DJ Dreadnought his own account`() {
        rows(connection, "SELECT concat(slug, ' ', instagram_url) FROM events.artist WHERE instagram_url IS NOT NULL ORDER BY slug") {
            it.getString(1)
        } shouldContainExactly
            listOf("dj-dreadnought https://www.instagram.com/djdreadnought/", "fatlip https://www.instagram.com/fatlip/")
        rows(
            connection,
            "SELECT a.slug FROM accounts.follow f JOIN events.artist a ON a.id = f.entity_id WHERE f.kind = 'artist'"
        ) { it.getString(1) } shouldContainExactly listOf("neobeo")
    }

    @Test
    fun `where only BonjourBen is stored, as on production, the row is renamed in place and keeps its links`() {
        val id = rows(connection, "SELECT id FROM events.artist WHERE slug = 'bonjour-ben'") { it.getLong(1) }.single()
        execute("DELETE FROM events.artist_slug_alias WHERE slug = 'bonjourben'")
        execute("UPDATE events.artist SET name = 'BonjourBen', slug = 'bonjourben' WHERE id = $id")
        rerun()
        rows(connection, "SELECT concat(id, ' ', name) FROM events.artist WHERE slug = 'bonjour-ben'") { it.getString(1) } shouldContainExactly
            listOf("$id Bonjour Ben")
        artistSlugs("bonjourben").shouldBeEmpty()
        aliases("bonjourben") shouldContainExactly listOf("bonjour-ben")
        lineup("manual:merge-bonjourben") shouldContainExactly listOf("bonjour-ben|4|EXTRA|2")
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
    fun `every slug in the file is the one its name takes, and every prefix is a source's`() {
        val prefixes = EventSource.entries.map { it.sourceIdPrefix }.toSet()
        tuples() shouldContainExactly MERGES.map { listOfNotNull(it.loser, it.loserName, it.survivor, it.prefix) }
        assertSoftly {
            MERGES.forEach { merge ->
                withClue(merge.loserName) {
                    SlugGenerator.slugify(merge.loserName) shouldBe merge.loser
                    artistSlugFor(merge.survivorName) shouldBe merge.survivor
                    // A correction folds the loser's spelling onto the survivor; a guarded pair has none, so a new
                    // billing of the bare name keeps its own row.
                    if (merge.prefix == null) {
                        artistSlugFor(merge.loserName) shouldBe merge.survivor
                    } else {
                        artistSlugFor(merge.loserName) shouldBe merge.loser
                        (merge.prefix in prefixes) shouldBe true
                        merge.sourceId.startsWith(merge.prefix) shouldBe true
                    }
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

    /** The value rows of the merge table, each as its quoted fields; a `NULL` prefix is left out. */
    private fun tuples(): List<List<String>> =
        migration
            .substringAfter("INSERT INTO artist_merge ")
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
        const val OTHER_NIGHT = "fitzroy:2026-12-26-night"
        const val ACCOUNT = "00000000-0000-0000-0000-000000000001"
        const val PLACE = 4

        /** A field in single quotes, a doubled quote inside it included. */
        val QUOTED = Regex("""'((?:[^']|'')*)'""")

        val MERGES =
            listOf(
                Merge("toxic", "toxic", "dj-toxic", "DJ Toxic", "alte_kantine:", "alte_kantine:2026-12-26"),
                Merge("neo-beo", "Neo Beo", "neobeo", "NeoBeo", null, "manual:merge-neo-beo"),
                Merge("bonjourben", "BonjourBen", "bonjour-ben", "Bonjour Ben", null, "manual:merge-bonjourben"),
                Merge("dreadnought", "Dreadnought", "dj-dreadnought", "DJ Dreadnought", "void_club:", "void_club:2026-12-26"),
                Merge("fat-lip", "Fat Lip", "fatlip", "fatlip", null, "manual:merge-fat-lip")
            )
    }
}
