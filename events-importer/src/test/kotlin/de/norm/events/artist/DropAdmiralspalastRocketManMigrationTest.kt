package de.norm.events.artist

import de.norm.events.POSTGRES_TEST_IMAGE
import de.norm.events.connect
import de.norm.events.execute
import de.norm.events.flyway
import de.norm.events.rows
import de.norm.events.slug.SlugGenerator
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.testcontainers.postgresql.PostgreSQLContainer
import java.sql.Connection

/** Runs V410 against the three nights that bill the biopical's title as an act, with and without another source's billing (#7818). */
class DropAdmiralspalastRocketManMigrationTest {
    @Test
    fun `the matched row and its links go, and the nights stay`() {
        afterMigrating(NIGHTS) { connection ->
            assertSoftly {
                artists(connection).shouldBeEmpty()
                rows(connection, "SELECT count(*) FROM events.event_artist") { it.getInt(1) }.single() shouldBe 0
                rows(connection, "SELECT source_id FROM events.event ORDER BY source_id") { it.getString(1) } shouldContainExactly NIGHTS
            }
        }
    }

    @Test
    fun `a row another source bills keeps its links`() {
        afterMigrating(NIGHTS + "berghain:rocket-man") { connection ->
            assertSoftly {
                artists(connection) shouldContainExactly listOf(SLUG)
                rows(connection, "SELECT count(*) FROM events.event_artist") { it.getInt(1) }.single() shouldBe NIGHTS.size + 1
            }
        }
    }

    @Test
    fun `the slug in the file is the one the name takes`() {
        SlugGenerator.slugify("Rocket Man") shouldBe SLUG
    }

    private fun artists(connection: Connection): List<String> = rows(connection, "SELECT slug FROM events.artist") { it.getString(1) }

    private fun afterMigrating(
        billingEvents: List<String>,
        check: (Connection) -> Unit
    ) {
        PostgreSQLContainer(POSTGRES_TEST_IMAGE).use { postgres ->
            postgres.start()
            flyway(postgres, "409").migrate()
            connect(postgres).use { connection ->
                execute(connection, "INSERT INTO events.venue (name, slug) VALUES ('Admiralspalast', 'admiralspalast')")
                execute(
                    connection,
                    "INSERT INTO events.artist (name, slug, musicbrainz_id, musicbrainz_match) " +
                        "VALUES ('Rocket Man', '$SLUG', '00000000-0000-0000-0000-000000000001', 'EXACT')"
                )
                billingEvents.forEachIndexed { index, sourceId ->
                    execute(
                        connection,
                        "INSERT INTO events.event (venue_id, title, slug, event_date, source_id) " +
                            "SELECT id, 'Night', 'night-$index', DATE '2027-05-27', '$sourceId' FROM events.venue"
                    )
                }
                execute(
                    connection,
                    "INSERT INTO events.event_artist (event_id, artist_id, billing_order, title_derived) " +
                        "SELECT e.id, a.id, 0, TRUE FROM events.event e, events.artist a"
                )
                flyway(postgres, "410").migrate()
                check(connection)
            }
        }
    }

    private companion object {
        const val SLUG = "rocket-man"
        val NIGHTS = (27..29).map { "admiralspalast:rocket-man-das-elton-john-biopical-2027-05-$it-2000" }
    }
}
