package de.norm.events.artist

import de.norm.events.POSTGRES_TEST_IMAGE
import de.norm.events.connect
import de.norm.events.flyway
import de.norm.events.rows
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.testcontainers.postgresql.PostgreSQLContainer
import java.sql.Connection

/** Runs V352 against the band Boris and a DJ row the sweep matched to the band's MBID, as on staging (#6549). */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class RejectSharedMusicBrainzIdMigrationTest {
    private val postgres = PostgreSQLContainer(POSTGRES_TEST_IMAGE)
    private lateinit var connection: Connection

    @BeforeAll
    fun migrateAndPlant() {
        postgres.start()
        connection = connect(postgres)
        flyway(postgres, "351").migrate()
        connection.createStatement().use { statement ->
            statement.execute("SET search_path TO events")
            statement.execute(enriched("boris", "The band.", credited = true))
            statement.execute(enriched("boris-weisser-hase", "The band.", credited = true))
            // A venue's own text has no credit, and stays.
            statement.execute(enriched("boris-duncker", "Resident wave DJ.", credited = false))
            statement.execute("INSERT INTO artist (name, slug, musicbrainz_id, musicbrainz_match) VALUES ('Melvins', 'melvins', '$OTHER', 'EXACT')")
        }
        flyway(postgres, "352").migrate()
    }

    private fun enriched(
        slug: String,
        description: String,
        credited: Boolean
    ): String {
        val credit =
            if (credited) "'Wikipedia', 'CC-BY-SA-4.0', 'https://en.wikipedia.org/wiki/Boris_(band)'" else "NULL, NULL, NULL"
        return """
            INSERT INTO artist (name, slug, musicbrainz_id, musicbrainz_match,
                                description, description_attribution, description_licence_id, description_source_url,
                                image_url, image_attribution, image_licence_id, image_source_url, website_url, spotify_url, country)
            VALUES ('Boris', '$slug', '$BAND', 'EXACT', '$description', $credit,
                    'https://upload.wikimedia.org/boris.jpg', 'Wikimedia Commons', 'CC-BY-SA-2.0',
                    'https://commons.wikimedia.org/wiki/File:Boris.jpg',
                    'https://borisheavyrocks.com/', 'https://open.spotify.com/artist/boris', 'JP')
            """.trimIndent()
    }

    @AfterAll
    fun stop() {
        connection.close()
        postgres.stop()
    }

    private fun artist(slug: String) =
        rows(
            connection,
            """
            SELECT musicbrainz_id, musicbrainz_match, description, image_url, website_url, spotify_url, country
            FROM events.artist WHERE slug = '$slug'
            """.trimIndent()
        ) { r -> (1..7).map { r.getString(it) } }.single()

    @Test
    fun `the oldest row keeps the MBID and everything the enrichment copied`() {
        artist("boris") shouldBe
            listOf(
                BAND,
                "EXACT",
                "The band.",
                "https://upload.wikimedia.org/boris.jpg",
                "https://borisheavyrocks.com/",
                "https://open.spotify.com/artist/boris",
                "JP"
            )
        artist("melvins")[0] shouldBe OTHER
    }

    @Test
    fun `a newer row loses the MBID, the copied picture, text and links, and keeps a venue's own text`() {
        assertSoftly {
            artist("boris-weisser-hase") shouldBe listOf(null, "AMBIGUOUS", null, null, null, null, null)
            artist("boris-duncker") shouldBe listOf(null, "AMBIGUOUS", "Resident wave DJ.", null, null, null, null)
        }
    }

    @Test
    fun `each newer row rejects the MBID, so the sweep never picks it again`() {
        rows(
            connection,
            """
            SELECT a.slug, r.musicbrainz_id FROM events.artist_musicbrainz_rejection r
            JOIN events.artist a ON a.id = r.artist_id ORDER BY a.slug
            """.trimIndent()
        ) { it.getString(1) to it.getString(2) } shouldBe listOf("boris-duncker" to BAND, "boris-weisser-hase" to BAND)
    }

    private companion object {
        const val BAND = "57652bf8-cfe8-42e7-b9a7-5572a7080d8d"
        const val OTHER = "d4e0f3a1-0000-4000-8000-000000000002"
    }
}
