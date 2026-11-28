package de.norm.events.artist

import de.norm.events.POSTGRES_TEST_IMAGE
import de.norm.events.connect
import de.norm.events.flyway
import de.norm.events.rows
import io.kotest.assertions.assertSoftly
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.testcontainers.postgresql.PostgreSQLContainer
import java.sql.Connection

/** Runs V292 against one row of each shape, and checks every slug in the file against [artistSlugFor]. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class RepairArtistCleanup20261128MigrationTest {
    private val postgres = PostgreSQLContainer(POSTGRES_TEST_IMAGE)
    private lateinit var connection: Connection

    @BeforeAll
    fun migrateAndPlant() {
        postgres.start()
        flyway(postgres, "291").migrate()
        connection = connect(postgres)
        connection.createStatement().use { statement ->
            statement.execute("SET search_path TO events")
            statement.execute("INSERT INTO venue (name, slug) VALUES ('Fixture', 'fixture')")
            ARTISTS.forEach { (slug, name, instagram) ->
                val link = instagram?.let { "'$it'" } ?: "NULL"
                statement.execute("INSERT INTO artist (name, slug, instagram_url) VALUES ('$name', '$slug', $link)")
            }
            LINEUPS.entries.forEachIndexed { index, (sourceId, slugs) ->
                statement.execute(
                    "INSERT INTO event (venue_id, title, slug, event_date, source_id) " +
                        "SELECT id, 'Night', 'night-$index', DATE '2026-12-03', '$sourceId' FROM venue"
                )
                slugs.forEachIndexed { order, slug ->
                    statement.execute(
                        "INSERT INTO event_artist (event_id, artist_id, role, billing_order, title_derived) SELECT e.id, a.id, 'HEADLINER', $order, FALSE " +
                            "FROM event e, artist a WHERE e.source_id = '$sourceId' AND a.slug = '$slug'"
                    )
                }
            }
        }
        flyway(postgres, "292").migrate()
    }

    @AfterAll
    fun stop() {
        connection.close()
        postgres.stop()
    }

    @Test
    fun `a hand-made row loses an RA tag that keeps nothing apart, and a tag beside another act stays`() {
        lineup("manual:prince-charles:2026-11-21-7-years-of-nude") shouldContainExactly listOf("Cosmo|cosmo|0")
        slugs() shouldNotContain "cosmo-kr"
        lineup("manual:rso-berlin:2026-11-28-xtrude") shouldContainExactly listOf("Bambi (FR)|bambi-fr|0")
    }

    @Test
    fun `a merge moves the loser's night onto the survivor, fills its empty link and leaves the slug as an alias`() {
        lineup("manual:villa-neukolln:2026-11-05-swing-night-the-timerag-department") shouldContainExactly
            listOf("Time Rag Department|time-rag-department|0")
        lineup("manual:villa-neukolln:2026-12-03-swing-night-time-rag-department") shouldContainExactly
            listOf("Time Rag Department|time-rag-department|0")
        slugs() shouldNotContain "the-timerag-department"
        rows(connection, "SELECT instagram_url FROM events.artist WHERE slug = 'time-rag-department'") { it.getString(1) }.single() shouldBe
            "https://www.instagram.com/timerag-masked/"
        rows(connection, "SELECT a.slug FROM events.artist_slug_alias s JOIN events.artist a ON a.id = s.artist_id WHERE s.slug = 'the-timerag-department'") {
            it.getString(1)
        } shouldContainExactly listOf("time-rag-department")
    }

    @Test
    fun `the format's row goes from silent green's night, and the act beside it stays`() {
        lineup("silent_green:2027-01-15-lake-memory") shouldContainExactly listOf("Luz González|luz-gonzalez|1")
        slugs() shouldNotContain "lake-memory"
    }

    @Test
    fun `every slug the file writes or matches is the slug of its name`() {
        val sql =
            javaClass
                .getResource("/db/migration/V292__repair_artist_cleanup_2026_11_28.sql")!!
                .readText()
                .lines()
        val renames = sql.mapNotNull { RENAME.matchEntire(it) }
        renames.size shouldBeGreaterThan 0
        assertSoftly {
            renames.forEach { withClue(it.value) { artistSlugFor(it.groupValues[2]) shouldBe it.groupValues[1] } }
        }
        val merges = sql.mapNotNull { MERGE.matchEntire(it) }
        merges.size shouldBeGreaterThan 0
        assertSoftly {
            merges.forEach { withClue(it.value) { artistSlugFor(HAND_MERGES[it.groupValues[1]] ?: it.groupValues[1]) shouldBe it.groupValues[2] } }
        }
        val drops = sql.mapNotNull { DROP.matchEntire(it) }
        drops.size shouldBeGreaterThan 0
        assertSoftly {
            drops.forEach { withClue(it.value) { artistSlugFor(it.groupValues[2]) shouldBe it.groupValues[1] } }
        }
    }

    private fun lineup(sourceId: String): List<String> =
        rows(
            connection,
            "SELECT concat_ws('|', a.name, a.slug, ea.billing_order) FROM events.event_artist ea JOIN events.artist a ON a.id = ea.artist_id " +
                "JOIN events.event e ON e.id = ea.event_id WHERE e.source_id = '$sourceId' ORDER BY ea.billing_order"
        ) { it.getString(1) }

    private fun slugs(): List<String> = rows(connection, "SELECT slug FROM events.artist") { it.getString(1) }

    private companion object {
        val ARTISTS =
            listOf(
                Triple("the-timerag-department", "The Timerag Department", "https://www.instagram.com/timerag-masked/"),
                Triple("time-rag-department", "Time Rag Department", null),
                Triple("lake-memory", "Lake [memory]", null),
                Triple("luz-gonzalez", "Luz González", null),
                Triple("cosmo-kr", "Cosmo (KR)", null),
                Triple("bambi-fr", "Bambi (FR)", null),
                Triple("bambi", "Bambi", null)
            )
        val LINEUPS =
            mapOf(
                "manual:villa-neukolln:2026-11-05-swing-night-the-timerag-department" to listOf("the-timerag-department"),
                "manual:villa-neukolln:2026-12-03-swing-night-time-rag-department" to listOf("time-rag-department"),
                "silent_green:2027-01-15-lake-memory" to listOf("lake-memory", "luz-gonzalez"),
                "manual:prince-charles:2026-11-21-7-years-of-nude" to listOf("cosmo-kr"),
                "manual:rso-berlin:2026-11-28-xtrude" to listOf("bambi-fr")
            )

        /** A hand-made row no NAME_CORRECTIONS entry folds, because no parser bills it: the survivor's own name. */
        val HAND_MERGES = mapOf("The Timerag Department" to "Time Rag Department")

        /** `(old_slug, prefix, slug, name)`. */
        val RENAME = Regex("""\s+\('[^']+',\s+'[a-z0-9_]+:',\s+'([^']+)',\s+'([^']+)'\)[,;]""")

        /** `(loser, loser_name, survivor)`; a drop's third value is a prefix and ends in a colon. */
        val MERGE = Regex("""\s+\('[^']+',\s+'([^']+)',\s+'([a-z0-9-]+)'\)[,;]""")

        /** `(slug, name, prefix)`. */
        val DROP = Regex("""\s+\('([^']+)',\s+'([^']+)',\s+'[a-z0-9_]+:'\)[,;]""")
    }
}
