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
 * Runs V322 against the rows of the /artist-cleanup run of 2026-12-06, then again where the rows are absent and where
 * another source bills them too. Every slug in the file is checked against the slug an import gives the name.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class RepairArtistCleanupDecember6MigrationTest {
    private val postgres = PostgreSQLContainer(POSTGRES_TEST_IMAGE)
    private lateinit var connection: Connection
    private val migration = requireNotNull(javaClass.getResource("/db/migration/V322__repair_artist_cleanup_2026_12_06.sql")).readText()

    @BeforeAll
    fun migrateAndPlant() {
        postgres.start()
        flyway(postgres, "321").migrate()
        connection = connect(postgres)
        execute("INSERT INTO events.venue (name, slug) VALUES ('Fixture', 'fixture')")
        EVENTS.forEachIndexed { index, sourceId ->
            execute(
                "INSERT INTO events.event (venue_id, title, slug, event_date, source_id) " +
                    "SELECT id, 'Night', 'night-$index', DATE '2026-12-06', '$sourceId' FROM events.venue"
            )
        }
        execute("INSERT INTO accounts.account (id, email, locale) VALUES ('$ACCOUNT', 'one@example.de', 'de')")
        plant()
        SURVIVORS.forEach { (name, slug) -> execute("INSERT INTO events.artist (name, slug) VALUES ('$name', '$slug')") }
        execute("UPDATE events.artist SET instagram_url = 'https://www.instagram.com/amok77/' WHERE slug = 'amok-77'")
        billPlanted()
        bill("wilco", TEMPODROM, 0)
        bill("wilco", FRANNZ, 1)
        bill("kiss", ARENA, 0)
        bill("dj-amok77", OTHER_NIGHT, 0)
        listOf("amok-77", "with-special-guest-heimlich-knuller").forEach { slug ->
            execute(
                "INSERT INTO accounts.follow (account_id, kind, entity_id) " +
                    "SELECT '$ACCOUNT'::uuid, 'artist', id FROM events.artist WHERE slug = '$slug'"
            )
        }
        flyway(postgres, "322").migrate()
    }

    @AfterAll
    fun stop() {
        connection.close()
        postgres.stop()
    }

    @Test
    fun `each act takes the place of the row that carried more than its name`() {
        lineup(SILENT_GREEN) shouldContainExactly listOf("mirjam-zadoff|4|EXTRA|2")
        lineup(KATER) shouldContainExactly listOf("heimlich-knuller|4|EXTRA|2")
        rows(connection, "SELECT name FROM events.artist WHERE slug = 'mirjam-zadoff'") { it.getString(1) } shouldContainExactly listOf("Mirjam Zadoff")
        artistSlugs("mirjam-zadoff-u-v-m-zum-programm-des-festivals-geht-es-hier", "with-special-guest-heimlich-knuller").shouldBeEmpty()
    }

    @Test
    fun `Crack Bellmer's Kiss moves to The Kiss, and the band another source bills keeps its row and its slug`() {
        lineup(CRACK_BELLMER) shouldContainExactly listOf("the-kiss|4|EXTRA|2")
        lineup(ARENA) shouldContainExactly listOf("kiss|0||")
        aliases("kiss").shouldBeEmpty()
    }

    @Test
    fun `the band's Tempodrom concert moves to wilco-2 and the DJ keeps wilco`() {
        lineup(TEMPODROM) shouldContainExactly listOf("wilco-2|0||")
        lineup(FRANNZ) shouldContainExactly listOf("wilco|1||")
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
        rows(connection, "SELECT instagram_url FROM events.artist WHERE slug = 'dj-amok77'") { it.getString(1) } shouldContainExactly
            listOf("https://www.instagram.com/amok77/")
    }

    @Test
    fun `the rows that are no act go`() {
        artistSlugs(*DROPS.map { it.first }.toTypedArray()).shouldBeEmpty()
        DROPS.forEach { (slug, _, prefix) -> lineup("$prefix$slug").shouldBeEmpty() }
    }

    @Test
    fun `a follower follows the act its row became`() {
        rows(
            connection,
            "SELECT a.slug FROM accounts.follow f JOIN events.artist a ON a.id = f.entity_id WHERE f.kind = 'artist' ORDER BY a.slug"
        ) { it.getString(1) } shouldContainExactly listOf("dj-amok77", "heimlich-knuller")
    }

    @Test
    fun `every slug in the file is the one its name takes, and every prefix is a source's`() {
        val prefixes = EventSource.entries.map { it.sourceIdPrefix }.toSet()
        tuples("replacement") shouldHaveSize 3
        tuples("artist_merge") shouldHaveSize MERGES.size
        tuples("artist_drop") shouldHaveSize DROPS.size
        assertSoftly {
            tuples("replacement").forEach { (oldSlug, prefix, slug, name) ->
                withClue(oldSlug) {
                    (prefix in prefixes) shouldBe true
                    artistSlugFor(name) shouldBe slug
                }
            }
            SlugGenerator.slugify("Mirjam Zadoff u.v.m. Zum Programm des Festivals geht es hier") shouldBe tuples("replacement")[0][0]
            SlugGenerator.slugify("… with special guest Heimlich Knüller") shouldBe tuples("replacement")[1][0]
            artistSlugFor("Kiss") shouldBe tuples("replacement")[2][0]
            artistSlugFor("Kiss", CRACK_BELLMER) shouldBe "the-kiss"
            artistSlugFor("Wilco", TEMPODROM) shouldBe "wilco-2"
            tuples("artist_merge").forEach { (loser, loserName, survivor) ->
                withClue(loserName) {
                    SlugGenerator.slugify(loserName) shouldBe loser
                    artistSlugFor(loserName) shouldBe survivor
                }
            }
            tuples("artist_drop").forEach { (slug, name, prefix) ->
                withClue(name) {
                    SlugGenerator.slugify(name) shouldBe slug
                    (prefix in prefixes) shouldBe true
                }
            }
        }
    }

    @Test
    fun `a row another source bills too stays with that billing`() {
        plant()
        // `kiss` is billed by the arena already.
        val kept = (REPLACED.map { it.first } + DROPS.map { it.first }) - "kiss"
        kept.forEach { bill(it, OTHER_NIGHT, 5) }
        billPlanted()
        try {
            rerun()
            artistSlugs(*kept.toTypedArray()) shouldHaveSize kept.size
            lineup(OTHER_NIGHT) shouldHaveSize kept.size + 1
            lineup(ARENA) shouldContainExactly listOf("kiss|0||")
        } finally {
            execute("DELETE FROM events.artist WHERE slug IN (${kept.joinToString { "'$it'" }})")
        }
    }

    @Test
    fun `an unbilled kiss row stays, because it is the band's`() {
        execute("DELETE FROM events.event_artist WHERE event_id = (SELECT id FROM events.event WHERE source_id = '$ARENA')")
        try {
            rerun()
            artistSlugs("kiss") shouldContainExactly listOf("kiss")
        } finally {
            bill("kiss", ARENA, 0)
        }
    }

    @Test
    fun `it changes nothing where the rows are absent, and a second run changes nothing`() {
        val before = snapshot()
        rerun()
        rerun()
        snapshot() shouldContainExactly before
    }

    /** Every row the migration acts on, unbilled. `kiss` stays from the first run, where the band keeps it. */
    private fun plant() {
        (REPLACED + MERGES.map { it.first to it.second } + DROPS.map { it.first to it.second }).forEach { (slug, name) ->
            execute("INSERT INTO events.artist (name, slug) VALUES ('$name', '$slug') ON CONFLICT (slug) DO NOTHING")
        }
    }

    /** Each planted row on the night of its own source, as the fifth act of the floor `EXTRA` in b2b slot 2. */
    private fun billPlanted() {
        bill(REPLACED[0].first, SILENT_GREEN, PLACE, onFloor = true)
        bill(REPLACED[1].first, KATER, PLACE, onFloor = true)
        bill(REPLACED[2].first, CRACK_BELLMER, PLACE, onFloor = true)
        MERGES.forEach { (loser, _, _) -> bill(loser, "manual:merge-$loser", PLACE, onFloor = true) }
        DROPS.forEach { (slug, _, prefix) -> bill(slug, "$prefix$slug", PLACE) }
    }

    private fun bill(
        artistSlug: String,
        sourceId: String,
        order: Int,
        onFloor: Boolean = false
    ) {
        execute(
            "INSERT INTO events.event_artist (event_id, artist_id, billing_order, title_derived, stage, slot) " +
                "SELECT e.id, a.id, $order, FALSE, ${if (onFloor) "'EXTRA', 2" else "NULL, NULL"} FROM events.event e, events.artist a " +
                "WHERE e.source_id = '$sourceId' AND a.slug = '$artistSlug'"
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

    /** The value rows the file inserts into its temporary [table], each as its quoted fields. */
    private fun tuples(table: String): List<List<String>> =
        migration
            .substringAfter("INSERT INTO $table ")
            .substringBefore(";")
            .lines()
            .drop(1)
            .map { line -> QUOTED.findAll(line).map { it.groupValues[1] }.toList() }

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

    private companion object {
        const val SILENT_GREEN = "silent_green:2026-11-28-frohes-festival"
        const val KATER = "kater:1989"
        const val CRACK_BELLMER = "crack_bellmer:somewhere-to-belong"
        const val TEMPODROM = "tempodrom:wilco_2027-06-26_20"
        const val FRANNZ = "frannz:10138"
        const val ARENA = "uber_arena:2027-05-01-kiss"
        const val OTHER_NIGHT = "fitzroy:2026-12-06-night"
        const val ACCOUNT = "00000000-0000-0000-0000-000000000001"
        const val PLACE = 4

        /** A field in single quotes; no name in the file holds one. */
        val QUOTED = Regex("""'([^']*)'""")

        /** Old slug to old name. */
        val REPLACED =
            listOf(
                "mirjam-zadoff-u-v-m-zum-programm-des-festivals-geht-es-hier" to "Mirjam Zadoff u.v.m. Zum Programm des Festivals geht es hier",
                "with-special-guest-heimlich-knuller" to "… with special guest Heimlich Knüller",
                "kiss" to "Kiss"
            )

        /** Loser slug, loser name, survivor slug. */
        val MERGES =
            listOf(
                Triple("21-vibez", "21 Vibez", "21vibez"),
                Triple("2f4r-gone", "2f4R gone", "2f4rgone"),
                Triple("amok-77", "Amok 77", "dj-amok77"),
                Triple("jay-kosy", "Jay Kosy", "jaykosy"),
                Triple("dj-yum-yum", "DJ Yum Yum", "dj-yumyum"),
                Triple("rabibti-atable", "Rabibti áTable", "rabibti-a-table"),
                Triple("eleptic", "Eleptic", "e-leptic")
            )

        /** Slug, name, source prefix. */
        val DROPS =
            listOf(
                Triple("boudica-i-gegen-floor", "Boudica I Gegen Floor", "kitkatclub:"),
                Triple("skin-floor", "Skin Floor", "kitkatclub:"),
                Triple("dragon-floor", "Dragon Floor", "kitkatclub:"),
                Triple("separe-floor", "Separé Floor", "kitkatclub:"),
                Triple("a-night", "a night", "lark:"),
                Triple("a-day-double", "a day double", "lark:"),
                Triple("cassiopeia", "Cassiopeia", "badehaus:")
            )

        val SURVIVORS =
            listOf(
                "21Vibez" to "21vibez",
                "2F4RGONE" to "2f4rgone",
                "DJ Amok77" to "dj-amok77",
                "JayKosy" to "jaykosy",
                "DJ YumYum" to "dj-yumyum",
                "Rabibti à table" to "rabibti-a-table",
                "e.leptic" to "e-leptic",
                "Heimlich Knüller" to "heimlich-knuller",
                "The Kiss" to "the-kiss",
                "Wilco" to "wilco"
            )

        val EVENTS =
            listOf(SILENT_GREEN, KATER, CRACK_BELLMER, TEMPODROM, FRANNZ, ARENA, OTHER_NIGHT) +
                MERGES.map { "manual:merge-${it.first}" } +
                DROPS.map { "${it.third}${it.first}" }
    }
}
