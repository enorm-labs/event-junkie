package de.norm.events.promoter

import de.norm.events.POSTGRES_TEST_IMAGE
import de.norm.events.connect
import de.norm.events.execute
import de.norm.events.flyway
import de.norm.events.rows
import de.norm.events.runMigration
import de.norm.events.slug.SlugGenerator
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.testcontainers.postgresql.PostgreSQLContainer
import java.sql.Connection

/** Runs V411 where only the bare "Artist" is stored, where an import stored the full name beside it, and where neither is. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class RenameArtistProductionPromoterMigrationTest {
    private val postgres = PostgreSQLContainer(POSTGRES_TEST_IMAGE)
    private lateinit var connection: Connection
    private val migration =
        requireNotNull(javaClass.getResource("/db/migration/V411__rename_artist_production_promoter.sql")).readText()

    @BeforeAll
    fun migrate() {
        postgres.start()
        flyway(postgres, "409").migrate()
        connection = connect(postgres)
        execute(connection, "SET search_path TO events")
        execute(connection, "INSERT INTO venue (name, slug) VALUES ('Fixture', 'fixture')")
        execute(connection, "INSERT INTO accounts.account (id, email, locale) VALUES ('$FIRST', 'one@example.de', 'de'), ('$SECOND', 'two@example.de', 'de')")
        execute(
            connection,
            "INSERT INTO event (venue_id, title, slug, event_date, source_id) " +
                "SELECT v.id, 'Night', 'night-' || n, DATE '2027-01-03', 'admiralspalast:' || n FROM venue v, generate_series(1, 3) n"
        )
    }

    @AfterAll
    fun stop() {
        connection.close()
        postgres.stop()
    }

    @BeforeEach
    fun clear() {
        execute(connection, "DELETE FROM accounts.follow")
        execute(connection, "DELETE FROM promoter")
    }

    @Test
    fun `renames the row in place, with its link and its follow`() {
        promoter("Artist", LOSER)
        promoter("All Artists", "all-artists")
        link(1, LOSER)
        follow(FIRST, LOSER)
        val id = idOf(LOSER)

        runMigration(connection, migration)

        promoterRows() shouldContainExactly listOf("all-artists|All Artists", "$SURVIVOR|Artist Production")
        idOf(SURVIVOR) shouldBe id
        links() shouldContainExactly listOf("1|$SURVIVOR")
        follows() shouldContainExactly listOf("$FIRST|$SURVIVOR")
        SlugGenerator.slugify(canonicalPromoterName("Artist Production GmbH")) shouldBe SURVIVOR
    }

    @Test
    fun `merges both rows, and links each night and each account once`() {
        promoter("Artist", LOSER)
        promoter("Artist Production", SURVIVOR)
        link(1, LOSER)
        link(2, LOSER)
        link(2, SURVIVOR)
        link(3, SURVIVOR)
        follow(FIRST, LOSER)
        follow(SECOND, LOSER)
        follow(SECOND, SURVIVOR)

        runMigration(connection, migration)

        promoterRows() shouldContainExactly listOf("$SURVIVOR|Artist Production")
        links() shouldContainExactly listOf("1|$SURVIVOR", "2|$SURVIVOR", "3|$SURVIVOR")
        follows() shouldContainExactly listOf("$FIRST|$SURVIVOR", "$SECOND|$SURVIVOR")
    }

    @Test
    fun `adds nothing where neither row is stored`() {
        runMigration(connection, migration)

        promoterRows().shouldBeEmpty()
    }

    private fun promoter(
        name: String,
        slug: String
    ) = execute(connection, "INSERT INTO promoter (name, slug) VALUES ('$name', '$slug')")

    private fun link(
        night: Int,
        slug: String
    ) = execute(
        connection,
        "INSERT INTO event_promoter (event_id, promoter_id) SELECT e.id, p.id FROM event e, promoter p " +
            "WHERE e.source_id = 'admiralspalast:$night' AND p.slug = '$slug'"
    )

    private fun follow(
        account: String,
        slug: String
    ) = execute(
        connection,
        "INSERT INTO accounts.follow (account_id, kind, entity_id) SELECT '$account'::uuid, 'promoter', id FROM promoter WHERE slug = '$slug'"
    )

    private fun idOf(slug: String): Long = rows(connection, "SELECT id FROM promoter WHERE slug = '$slug'") { it.getLong(1) }.single()

    private fun promoterRows(): List<String> = rows(connection, "SELECT concat_ws('|', slug, name) FROM promoter ORDER BY slug") { it.getString(1) }

    private fun links(): List<String> =
        rows(
            connection,
            "SELECT concat_ws('|', split_part(e.source_id, ':', 2), p.slug) FROM event_promoter ep " +
                "JOIN promoter p ON p.id = ep.promoter_id JOIN event e ON e.id = ep.event_id ORDER BY 1"
        ) { it.getString(1) }

    private fun follows(): List<String> =
        rows(
            connection,
            "SELECT concat_ws('|', f.account_id, p.slug) FROM accounts.follow f JOIN promoter p ON p.id = f.entity_id ORDER BY 1"
        ) { it.getString(1) }

    private companion object {
        const val LOSER = "artist"
        const val SURVIVOR = "artist-production"
        const val FIRST = "00000000-0000-0000-0000-000000000001"
        const val SECOND = "00000000-0000-0000-0000-000000000002"
    }
}
