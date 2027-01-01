package de.norm.events.artist

import de.norm.events.POSTGRES_TEST_IMAGE
import de.norm.events.connect
import de.norm.events.execute
import de.norm.events.flyway
import de.norm.events.rows
import io.kotest.matchers.collections.shouldContainExactly
import org.junit.jupiter.api.Test
import org.testcontainers.postgresql.PostgreSQLContainer

/** Runs V416 against the two aliases V392 left, beside a rename's alias, and against the same slugs on other artists (#7954). */
class DropBareNameSlugAliasesMigrationTest {
    @Test
    fun `the two DJs lose the bare name's alias, and a rename's alias stays`() {
        aliasesAfterMigrating("toxic" to "dj-toxic", "dreadnought" to "dj-dreadnought", "bonjourben" to "bonjour-ben") shouldContainExactly
            listOf("bonjourben bonjour-ben")
    }

    @Test
    fun `an alias of the same slug on another artist stays`() {
        aliasesAfterMigrating("toxic" to "toxic-band", "dreadnought" to "dj-toxic") shouldContainExactly
            listOf("dreadnought dj-toxic", "toxic toxic-band")
    }

    /** The aliases left, as `alias artist`, after V416 ran over [aliases], each an alias to its artist's slug. */
    private fun aliasesAfterMigrating(vararg aliases: Pair<String, String>): List<String> =
        PostgreSQLContainer(POSTGRES_TEST_IMAGE).use { postgres ->
            postgres.start()
            flyway(postgres, "415").migrate()
            connect(postgres).use { connection ->
                aliases.forEach { (alias, artist) ->
                    execute(connection, "INSERT INTO events.artist (name, slug) VALUES ('$artist', '$artist')")
                    execute(
                        connection,
                        "INSERT INTO events.artist_slug_alias (slug, artist_id) SELECT '$alias', id FROM events.artist WHERE slug = '$artist'"
                    )
                }
                flyway(postgres, "416").migrate()
                rows(
                    connection,
                    "SELECT alias.slug || ' ' || a.slug FROM events.artist_slug_alias alias " +
                        "JOIN events.artist a ON a.id = alias.artist_id ORDER BY alias.slug"
                ) { it.getString(1) }
            }
        }
}
