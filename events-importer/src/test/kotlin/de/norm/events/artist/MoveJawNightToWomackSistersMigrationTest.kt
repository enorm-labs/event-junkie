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
 * Runs V323 against staging's fused `J.A.W with The Womack Sisters` row, billed at Lido after an opener and at Festsaal
 * Kreuzberg beside a stored act row, then again where the row is absent and where another source bills it too (#6056).
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class MoveJawNightToWomackSistersMigrationTest {
    private val postgres = PostgreSQLContainer(POSTGRES_TEST_IMAGE)
    private lateinit var connection: Connection

    @BeforeAll
    fun migrateAndPlant() {
        postgres.start()
        flyway(postgres, "321").migrate()
        connection = connect(postgres)
        connection.createStatement().use { statement ->
            statement.execute("SET search_path TO events")
            statement.execute("INSERT INTO venue (name, slug) VALUES ('Fixture', 'fixture')")
            EVENTS.forEachIndexed { index, sourceId ->
                statement.execute(
                    "INSERT INTO event (venue_id, title, slug, event_date, source_id) " +
                        "SELECT id, 'J.A.W with The Womack Sisters', 'night-$index', DATE '2026-12-12', '$sourceId' FROM venue"
                )
            }
            statement.execute("INSERT INTO artist (name, slug) VALUES ('Opener', 'opener')")
            statement.execute("INSERT INTO accounts.account (id, email, locale) VALUES ('$ACCOUNT', 'one@example.de', 'de')")
        }
        plantFused()
        bill("opener", LIDO_NIGHT, 0, "SUPPORT")
        bill(FUSED, LIDO_NIGHT, 1, "HEADLINER")
        bill(FUSED, FESTSAAL_NIGHT, 0, "HEADLINER")
        connection.createStatement().use {
            it.execute(
                "INSERT INTO accounts.follow (account_id, kind, entity_id) SELECT '$ACCOUNT'::uuid, 'artist', id FROM events.artist WHERE slug = '$FUSED'"
            )
        }
        flyway(postgres, "323").migrate()
    }

    @AfterAll
    fun stop() {
        connection.close()
        postgres.stop()
    }

    @Test
    fun `the act takes the fused row's place with its role and position at both venues`() {
        lineup(LIDO_NIGHT) shouldContainExactly listOf("opener|0|SUPPORT", "$ACT|1|HEADLINER")
        lineup(FESTSAAL_NIGHT) shouldContainExactly listOf("$ACT|0|HEADLINER")
        rows(connection, "SELECT name FROM events.artist WHERE slug = '$ACT'") { it.getString(1) } shouldContainExactly listOf("The Womack Sisters")
    }

    @Test
    fun `the prefixes are the two venues', and the slugs are the ones an import resolves the names to`() {
        EventSource.LIDO.sourceIdPrefix shouldBe "lido:"
        EventSource.FESTSAAL.sourceIdPrefix shouldBe "festsaal:"
        artistSlugFor("THE WOMACK SISTERS", LIDO_NIGHT) shouldBe ACT
        artistSlugFor("J.A.W with The Womack Sisters", LIDO_NIGHT) shouldBe FUSED
    }

    @Test
    fun `the fused row billed only by the two venues goes, and its follower follows the act`() {
        artistIds(FUSED).shouldBeEmpty()
        rows(
            connection,
            "SELECT a.slug FROM accounts.follow f JOIN events.artist a ON a.id = f.entity_id WHERE f.kind = 'artist'"
        ) { it.getString(1) } shouldContainExactly listOf(ACT)
    }

    @Test
    fun `a stored act row is reused, and a fused row another source bills stays with that billing`() {
        val actId = artistIds(ACT).single()
        plantFused()
        bill(FUSED, SECOND_LIDO_NIGHT, 0, "HEADLINER")
        bill(FUSED, OTHER_SOURCE_NIGHT, 0, "HEADLINER")
        try {
            rerun()
            artistIds(ACT) shouldContainExactly listOf(actId)
            artistIds(FUSED).size shouldBe 1
            lineup(SECOND_LIDO_NIGHT) shouldContainExactly listOf("$ACT|0|HEADLINER")
            lineup(OTHER_SOURCE_NIGHT) shouldContainExactly listOf("$FUSED|0|HEADLINER")
        } finally {
            connection.createStatement().use {
                it.execute("DELETE FROM events.artist WHERE slug = '$FUSED'")
                it.execute(
                    "DELETE FROM events.event_artist ea USING events.event e " +
                        "WHERE e.id = ea.event_id AND e.source_id IN ('$SECOND_LIDO_NIGHT', '$OTHER_SOURCE_NIGHT')"
                )
            }
        }
    }

    @Test
    fun `it changes nothing where the fused row is absent, and a second run changes nothing`() {
        val before = snapshot()
        rerun()
        rerun()
        snapshot() shouldContainExactly before
    }

    private fun plantFused() {
        connection.createStatement().use { it.execute("INSERT INTO events.artist (name, slug) VALUES ('J.A.W with The Womack Sisters', '$FUSED')") }
    }

    private fun bill(
        artistSlug: String,
        sourceId: String,
        order: Int,
        role: String
    ) {
        connection.createStatement().use {
            it.execute(
                "INSERT INTO events.event_artist (event_id, artist_id, role, billing_order) " +
                    "SELECT e.id, a.id, '$role', $order FROM events.event e, events.artist a WHERE e.source_id = '$sourceId' AND a.slug = '$artistSlug'"
            )
        }
    }

    /** The migration's statements again in one transaction, as Flyway runs them: its temporary tables drop on commit. */
    private fun rerun() {
        connection.autoCommit = false
        try {
            connection.createStatement().use { statement ->
                statement.execute("SET LOCAL search_path TO events")
                statement.execute(requireNotNull(javaClass.getResource("/db/migration/V323__move_jaw_night_to_womack_sisters.sql")).readText())
            }
            connection.commit()
        } finally {
            connection.autoCommit = true
        }
    }

    private fun artistIds(slug: String): List<Long> = rows(connection, "SELECT id FROM events.artist WHERE slug = '$slug'") { it.getLong(1) }

    private fun lineup(sourceId: String): List<String> =
        rows(
            connection,
            "SELECT concat_ws('|', a.slug, ea.billing_order, ea.role) " +
                "FROM events.event_artist ea JOIN events.artist a ON a.id = ea.artist_id JOIN events.event e ON e.id = ea.event_id " +
                "WHERE e.source_id = '$sourceId' ORDER BY ea.billing_order"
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
        const val FUSED = "j-a-w-with-the-womack-sisters"
        const val ACT = "the-womack-sisters"
        const val LIDO_NIGHT = "lido:2026-12-12-j-a-w-with-the-womack-sisters-live-"
        const val SECOND_LIDO_NIGHT = "lido:2026-12-19-second-night"
        const val FESTSAAL_NIGHT = "festsaal:12345"
        const val OTHER_SOURCE_NIGHT = "huxleys:2026-12-12-night"
        const val ACCOUNT = "00000000-0000-0000-0000-000000000001"
        val EVENTS = listOf(LIDO_NIGHT, SECOND_LIDO_NIGHT, FESTSAAL_NIGHT, OTHER_SOURCE_NIGHT)
    }
}
