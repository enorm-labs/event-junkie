package de.norm.events.artist

import de.norm.events.POSTGRES_TEST_IMAGE
import de.norm.events.connect
import de.norm.events.flyway
import de.norm.events.rows
import de.norm.events.slug.SlugGenerator
import io.kotest.assertions.assertSoftly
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
 * Runs V395 against the twins production holds, then where only the misspelled row is stored and where neither is.
 * Every slug in the file is checked against the slug an import gives the name.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class MergeArtistVildjhartaMigrationTest {
    private val postgres = PostgreSQLContainer(POSTGRES_TEST_IMAGE)
    private lateinit var connection: Connection
    private val migration =
        requireNotNull(javaClass.getResource("/db/migration/V395__merge_artist_vildjharta_into_vildhjarta.sql")).readText()

    @BeforeAll
    fun migrateAndPlant() {
        postgres.start()
        flyway(postgres, "394").migrate()
        connection = connect(postgres)
        execute("INSERT INTO events.venue (name, slug) VALUES ('Fixture', 'fixture')")
        listOf(MUSIC_HALL, HOLE_44).forEachIndexed { index, sourceId ->
            execute(
                "INSERT INTO events.event (venue_id, title, slug, event_date, source_id) " +
                    "SELECT id, 'Night', 'night-$index', DATE '2027-10-09', '$sourceId' FROM events.venue"
            )
        }
        execute("INSERT INTO accounts.account (id, email, locale) VALUES ('$ACCOUNT', 'one@example.de', 'de')")
        execute("INSERT INTO events.artist (name, slug) VALUES ('Vildhjarta', 'vildhjarta')")
        execute(
            "INSERT INTO events.artist (name, slug, instagram_url) " +
                "VALUES ('Vildjharta', 'vildjharta', 'https://www.instagram.com/vildhjarta/')"
        )
        bill("vildjharta", MUSIC_HALL, 2)
        bill("vildjharta", HOLE_44, 3)
        bill("vildhjarta", HOLE_44, 2)
        execute(
            "INSERT INTO accounts.follow (account_id, kind, entity_id) " +
                "SELECT '$ACCOUNT'::uuid, 'artist', id FROM events.artist WHERE slug = 'vildjharta'"
        )
        flyway(postgres, "395").migrate()
    }

    @AfterAll
    fun stop() {
        connection.close()
        postgres.stop()
    }

    @Test
    fun `the misspelled row's links, profile link, follower and slug go to Vildhjarta`() {
        assertSoftly {
            artistSlugs().shouldContainExactly("vildhjarta")
            lineup(MUSIC_HALL) shouldContainExactly listOf("vildhjarta|2")
            lineup(HOLE_44) shouldContainExactly listOf("vildhjarta|2")
            aliases("vildjharta") shouldContainExactly listOf("vildhjarta")
            rows(connection, "SELECT instagram_url FROM events.artist WHERE slug = 'vildhjarta'") { it.getString(1) } shouldContainExactly
                listOf("https://www.instagram.com/vildhjarta/")
            rows(
                connection,
                "SELECT a.slug FROM accounts.follow f JOIN events.artist a ON a.id = f.entity_id WHERE f.kind = 'artist'"
            ) { it.getString(1) } shouldContainExactly listOf("vildhjarta")
        }
    }

    @Test
    fun `where only the misspelled row is stored, it is renamed in place and keeps its links`() {
        val id = rows(connection, "SELECT id FROM events.artist WHERE slug = 'vildhjarta'") { it.getLong(1) }.single()
        execute("DELETE FROM events.artist_slug_alias WHERE slug = 'vildjharta'")
        execute("UPDATE events.artist SET name = 'Vildjharta', slug = 'vildjharta' WHERE id = $id")
        rerun()
        assertSoftly {
            rows(connection, "SELECT concat(id, ' ', name, ' ', slug) FROM events.artist") { it.getString(1) } shouldContainExactly
                listOf("$id Vildhjarta vildhjarta")
            aliases("vildjharta") shouldContainExactly listOf("vildhjarta")
            lineup(MUSIC_HALL) shouldContainExactly listOf("vildhjarta|2")
        }
    }

    @Test
    fun `the slugs in the file are the ones the names take`() {
        assertSoftly {
            SlugGenerator.slugify("Vildjharta") shouldBe "vildjharta"
            artistSlugFor("Vildhjarta") shouldBe "vildhjarta"
            artistSlugFor("Vildjharta") shouldBe "vildhjarta"
        }
    }

    @Test
    fun `a second run changes nothing, and neither does a run without the rows`() {
        val before = snapshot()
        rerun()
        snapshot() shouldContainExactly before
        val empty = PostgreSQLContainer(POSTGRES_TEST_IMAGE)
        empty.start()
        try {
            flyway(empty, "395").migrate()
            connect(empty).use { fresh ->
                rows(fresh, "SELECT slug FROM events.artist_slug_alias") { it.getString(1) }.shouldBeEmpty()
            }
        } finally {
            empty.stop()
        }
    }

    private fun bill(
        artistSlug: String,
        sourceId: String,
        order: Int
    ) {
        execute(
            "INSERT INTO events.event_artist (event_id, artist_id, billing_order, title_derived) " +
                "SELECT e.id, a.id, $order, FALSE FROM events.event e, events.artist a " +
                "WHERE e.source_id = '$sourceId' AND a.slug = '$artistSlug'"
        )
    }

    private fun execute(sql: String) {
        connection.createStatement().use { it.execute(sql) }
    }

    /** The migration's statements again in one transaction, as Flyway runs them: its temporary table drops on commit. */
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

    private fun artistSlugs(): List<String> = rows(connection, "SELECT slug FROM events.artist ORDER BY slug") { it.getString(1) }

    private fun aliases(slug: String): List<String> =
        rows(
            connection,
            "SELECT a.slug FROM events.artist_slug_alias alias JOIN events.artist a ON a.id = alias.artist_id WHERE alias.slug = '$slug'"
        ) { it.getString(1) }

    private fun lineup(sourceId: String): List<String> =
        rows(
            connection,
            "SELECT concat(a.slug, '|', ea.billing_order) FROM events.event_artist ea " +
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
        const val MUSIC_HALL = "uber_eats_music_hall:meshuggah/2027-10-09-2000"
        const val HOLE_44 = "hole44:2027-10-09"
        const val ACCOUNT = "00000000-0000-0000-0000-000000000001"
    }
}
