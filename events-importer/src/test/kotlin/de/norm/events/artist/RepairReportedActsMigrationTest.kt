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
 * Runs V320 against the three reported rows of events 17011, 14982 and 5429, then again where the rows are absent and
 * where another source bills them too.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class RepairReportedActsMigrationTest {
    private val postgres = PostgreSQLContainer(POSTGRES_TEST_IMAGE)
    private lateinit var connection: Connection

    @BeforeAll
    fun migrateAndPlant() {
        postgres.start()
        flyway(postgres, "319").migrate()
        connection = connect(postgres)
        connection.createStatement().use { statement ->
            statement.execute("SET search_path TO events")
            statement.execute("INSERT INTO venue (name, slug) VALUES ('Fixture', 'fixture')")
            EVENTS.forEachIndexed { index, sourceId ->
                statement.execute(
                    "INSERT INTO event (venue_id, title, slug, event_date, source_id) " +
                        "SELECT id, 'Night', 'night-$index', DATE '2026-12-06', '$sourceId' FROM venue"
                )
            }
            statement.execute("INSERT INTO artist (name, slug) VALUES ('Poppe', 'poppe'), ('Fuxia', 'fuxia')")
            statement.execute("INSERT INTO accounts.account (id, email, locale) VALUES ('$ACCOUNT', 'one@example.de', 'de')")
        }
        plant()
        bill("poppe", CABARET_NIGHT, 0)
        bill(SENTENCE_NAME, CABARET_NIGHT, 1)
        bill(PROGRAMME_NAME, MICRO_CONCERT, 0)
        bill("fuxia", CLUB_WEEKEND, 0)
        bill(SLOT_NOTE, CLUB_WEEKEND, 1)
        connection.createStatement().use {
            it.execute(
                "INSERT INTO accounts.follow (account_id, kind, entity_id) " +
                    "SELECT '$ACCOUNT'::uuid, 'artist', id FROM events.artist WHERE slug = '$SENTENCE_NAME'"
            )
        }
        flyway(postgres, "320").migrate()
    }

    @AfterAll
    fun stop() {
        connection.close()
        postgres.stop()
    }

    @Test
    fun `each act takes the reported row's place, and the slot note goes`() {
        lineup(CABARET_NIGHT) shouldContainExactly listOf("poppe|0", "henry-mouat|1")
        lineup(MICRO_CONCERT) shouldContainExactly listOf("rundfunk-sinfonieorchester-berlin|0")
        lineup(CLUB_WEEKEND) shouldContainExactly listOf("fuxia|0")
        artistSlugs(SENTENCE_NAME, PROGRAMME_NAME, SLOT_NOTE).shouldBeEmpty()
        rows(connection, "SELECT name FROM events.artist WHERE slug IN ('henry-mouat', 'rundfunk-sinfonieorchester-berlin') ORDER BY name") {
            it.getString(1)
        } shouldContainExactly listOf("Henry Mouat", "Rundfunk-Sinfonieorchester Berlin")
    }

    @Test
    fun `the prefixes are the sources' and the new slugs are the ones an import resolves the names to`() {
        EventSource.EIGHT_HUNDRED_A.sourceIdPrefix shouldBe "eight_hundred_a:"
        EventSource.HUMBOLDT_FORUM.sourceIdPrefix shouldBe "humboldt_forum:"
        EventSource.SISYPHOS.sourceIdPrefix shouldBe "sisyphos:"
        artistSlugFor("Henry Mouat", CABARET_NIGHT) shouldBe "henry-mouat"
        artistSlugFor("Rundfunk-Sinfonieorchester Berlin", MICRO_CONCERT) shouldBe "rundfunk-sinfonieorchester-berlin"
    }

    @Test
    fun `the follower of a replaced row follows the act`() {
        rows(
            connection,
            "SELECT a.slug FROM accounts.follow f JOIN events.artist a ON a.id = f.entity_id WHERE f.kind = 'artist'"
        ) { it.getString(1) } shouldContainExactly listOf("henry-mouat")
    }

    @Test
    fun `a row another source bills too stays with that billing`() {
        plant()
        listOf(SENTENCE_NAME, PROGRAMME_NAME, SLOT_NOTE).forEach { bill(it, OTHER_SOURCE_NIGHT, 5) }
        try {
            rerun()
            artistSlugs(SENTENCE_NAME, PROGRAMME_NAME, SLOT_NOTE) shouldContainExactly listOf(SENTENCE_NAME, SLOT_NOTE, PROGRAMME_NAME)
            lineup(OTHER_SOURCE_NIGHT).size shouldBe 3
        } finally {
            connection.createStatement().use {
                it.execute("DELETE FROM events.artist WHERE slug IN ('$SENTENCE_NAME', '$PROGRAMME_NAME', '$SLOT_NOTE')")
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

    private fun plant() {
        connection.createStatement().use {
            it.execute(
                "INSERT INTO events.artist (name, slug) VALUES ('and Henry Mouat.', '$SENTENCE_NAME'), " +
                    "('Macht hoch die Tür', '$PROGRAMME_NAME'), ('*Chill Halle', '$SLOT_NOTE')"
            )
        }
    }

    private fun bill(
        artistSlug: String,
        sourceId: String,
        order: Int
    ) {
        connection.createStatement().use {
            it.execute(
                "INSERT INTO events.event_artist (event_id, artist_id, billing_order, title_derived) " +
                    "SELECT e.id, a.id, $order, TRUE FROM events.event e, events.artist a " +
                    "WHERE e.source_id = '$sourceId' AND a.slug = '$artistSlug'"
            )
        }
    }

    /** The migration's statements again in one transaction, as Flyway runs them: its temporary tables drop on commit. */
    private fun rerun() {
        connection.autoCommit = false
        try {
            connection.createStatement().use { statement ->
                statement.execute("SET LOCAL search_path TO events")
                statement.execute(requireNotNull(javaClass.getResource("/db/migration/V320__repair_reported_acts_2026_12_06.sql")).readText())
            }
            connection.commit()
        } finally {
            connection.autoCommit = true
        }
    }

    private fun artistSlugs(vararg slugs: String): List<String> =
        rows(connection, "SELECT slug FROM events.artist WHERE slug IN (${slugs.joinToString { "'$it'" }}) ORDER BY slug") { it.getString(1) }

    private fun lineup(sourceId: String): List<String> =
        rows(
            connection,
            "SELECT concat_ws('|', a.slug, ea.billing_order) FROM events.event_artist ea JOIN events.artist a ON a.id = ea.artist_id " +
                "JOIN events.event e ON e.id = ea.event_id WHERE e.source_id = '$sourceId' ORDER BY ea.billing_order, a.slug"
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
        const val SENTENCE_NAME = "and-henry-mouat"
        const val PROGRAMME_NAME = "macht-hoch-die-tur"
        const val SLOT_NOTE = "chill-halle"
        const val CABARET_NIGHT = "eight_hundred_a:0ad47a04"
        const val MICRO_CONCERT = "humboldt_forum:174613-202612061400"
        const val CLUB_WEEKEND = "sisyphos:2026-12-04"
        const val OTHER_SOURCE_NIGHT = "fitzroy:2026-12-06-night"
        const val ACCOUNT = "00000000-0000-0000-0000-000000000001"
        val EVENTS = listOf(CABARET_NIGHT, MICRO_CONCERT, CLUB_WEEKEND, OTHER_SOURCE_NIGHT)
    }
}
