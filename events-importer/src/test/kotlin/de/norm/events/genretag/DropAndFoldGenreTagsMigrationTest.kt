package de.norm.events.genretag

import de.norm.events.POSTGRES_TEST_IMAGE
import de.norm.events.connect
import de.norm.events.flyway
import de.norm.events.rows
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.testcontainers.postgresql.PostgreSQLContainer
import java.sql.Connection

/** Runs V338 against nights that carry a dropped tag, a folded tag beside its survivor, or a tag split by its neighbours. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class DropAndFoldGenreTagsMigrationTest {
    private val postgres = PostgreSQLContainer(POSTGRES_TEST_IMAGE)
    private lateinit var connection: Connection

    @BeforeAll
    fun migrateAndPlant() {
        postgres.start()
        flyway(postgres, "337").migrate()
        connection = connect(postgres)
        connection.createStatement().use { statement ->
            statement.execute("SET search_path TO events")
            statement.execute("INSERT INTO venue (name, slug) VALUES ('Fixture', 'fixture')")
            statement.execute(
                "INSERT INTO genre_tag (name, slug, family) VALUES " +
                    "('NDH', 'ndh', 'metal'), ('Neue Deutsche Härte', 'neue-deutsche-harte', 'metal'), " +
                    "('alt-indie', 'alt-indie', 'rock'), ('Indie', 'indie', 'rock'), " +
                    "('Movie Anthems', 'movie-anthems', 'charts'), ('Alltime Favorites', 'alltime-favorites', 'charts'), " +
                    "('Charts', 'charts', 'charts'), ('Lady Gaga', 'lady-gaga', NULL), ('Pop', 'pop', 'pop'), " +
                    "('Top40', 'top40', 'charts'), ('Garage', 'garage', 'rock'), ('Dubstep', 'dubstep', 'electronic'), " +
                    "('Punk', 'punk', 'punk'), ('Crossover', 'crossover', 'rock'), ('Jazz', 'jazz', 'jazz-blues')"
            )
            statement.execute(
                "INSERT INTO event (venue_id, title, slug, event_date, source_id) " +
                    "SELECT id, 'Metal', 'metal', DATE '2026-12-12', '$METAL' FROM venue UNION ALL " +
                    "SELECT id, 'Indie', 'indie', DATE '2026-12-13', '$INDIE' FROM venue UNION ALL " +
                    "SELECT id, 'Party', 'party', DATE '2026-12-14', '$PARTY' FROM venue UNION ALL " +
                    "SELECT id, 'Fandom', 'fandom', DATE '2026-12-15', '$FANDOM' FROM venue UNION ALL " +
                    "SELECT id, 'Bass', 'bass', DATE '2026-12-16', '$BASS' FROM venue UNION ALL " +
                    "SELECT id, 'Garage', 'garage', DATE '2026-12-17', '$GARAGE' FROM venue UNION ALL " +
                    "SELECT id, 'Trio', 'trio', DATE '2026-12-18', '$TRIO' FROM venue UNION ALL " +
                    "SELECT id, 'Thrash', 'thrash', DATE '2026-12-19', '$THRASH' FROM venue"
            )
            statement.execute(
                "INSERT INTO event_genre_tag (event_id, genre_tag_id) SELECT e.id, g.id FROM event e, genre_tag g " +
                    "WHERE (e.source_id = '$METAL' AND g.slug IN ('ndh', 'neue-deutsche-harte')) " +
                    "OR (e.source_id = '$INDIE' AND g.slug = 'alt-indie') " +
                    "OR (e.source_id = '$PARTY' AND g.slug IN ('movie-anthems', 'alltime-favorites', 'top40')) " +
                    "OR (e.source_id = '$BASS' AND g.slug IN ('garage', 'dubstep')) " +
                    "OR (e.source_id = '$GARAGE' AND g.slug IN ('garage', 'punk')) " +
                    "OR (e.source_id = '$TRIO' AND g.slug IN ('crossover', 'jazz')) " +
                    "OR (e.source_id = '$THRASH' AND g.slug = 'crossover') " +
                    "OR (e.source_id = '$FANDOM' AND g.slug IN ('lady-gaga', 'pop'))"
            )
        }
        flyway(postgres, "338").migrate()
    }

    @AfterAll
    fun stop() {
        connection.close()
        postgres.stop()
    }

    @Test
    fun `each folded tag becomes its survivor, once per night`() {
        tagsOf(METAL) shouldContainExactly listOf("neue-deutsche-harte")
        tagsOf(INDIE) shouldContainExactly listOf("indie")
        tagsOf(PARTY) shouldContainExactly listOf("charts")
    }

    @Test
    fun `Garage and Crossover follow the night's other tags`() {
        tagsOf(BASS) shouldContainExactlyInAnyOrder listOf("uk-garage", "dubstep")
        tagsOf(GARAGE) shouldContainExactlyInAnyOrder listOf("garage-rock", "punk")
        tagsOf(TRIO) shouldContainExactly listOf("jazz")
        tagsOf(THRASH) shouldContainExactly listOf("crossover")
    }

    @Test
    fun `a dropped tag leaves the night's real genres alone`() {
        tagsOf(FANDOM) shouldContainExactlyInAnyOrder listOf("pop")
    }

    @Test
    fun `the dropped and folded tags are gone from the genre list`() {
        rows(
            connection,
            "SELECT slug FROM events.genre_tag WHERE slug IN ('ndh', 'alt-indie', 'movie-anthems', 'alltime-favorites', 'lady-gaga', " +
                "'top40', 'garage')"
        ) { it.getString(1) }.shouldBeEmpty()
    }

    private fun tagsOf(sourceId: String): List<String> =
        rows(
            connection,
            "SELECT g.slug FROM events.event_genre_tag eg JOIN events.genre_tag g ON g.id = eg.genre_tag_id " +
                "JOIN events.event e ON e.id = eg.event_id WHERE e.source_id = '$sourceId'"
        ) { it.getString(1) }

    private companion object {
        const val METAL = "fixture:metal"
        const val INDIE = "fixture:indie"
        const val PARTY = "fixture:party"
        const val FANDOM = "fixture:fandom"
        const val BASS = "fixture:bass"
        const val GARAGE = "fixture:garage"
        const val TRIO = "fixture:trio"
        const val THRASH = "fixture:thrash"
    }
}
