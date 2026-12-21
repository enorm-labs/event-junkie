package de.norm.events.venue

import de.norm.events.POSTGRES_TEST_IMAGE
import de.norm.events.connect
import de.norm.events.flyway
import de.norm.events.rows
import io.kotest.matchers.collections.shouldContainExactly
import org.junit.jupiter.api.Test
import org.testcontainers.postgresql.PostgreSQLContainer

/** Runs V385 against venues and promoters with a dead link, with a link set by hand since, and one the file does not name. */
class ReplaceDeadInstagramLinksMigrationTest {
    @Test
    fun `it replaces or removes a dead link and keeps every other`() {
        PostgreSQLContainer(POSTGRES_TEST_IMAGE).use { postgres ->
            postgres.start()
            flyway(postgres, "384").migrate()
            connect(postgres).use { connection ->
                connection.createStatement().use {
                    it.execute(
                        "INSERT INTO events.venue (name, slug, instagram_url) VALUES " +
                            "('Club OST', 'club-ost', 'https://www.instagram.com/club.ost/'), " +
                            "('Kantine am Berghain', 'kantine-am-berghain', 'https://www.instagram.com/berghain_ostgut/'), " +
                            "('Lido', 'lido', 'https://www.instagram.com/lidoberlin/'), " +
                            "('Torte', 'torte', 'https://www.instagram.com/by_hand/')"
                    )
                    it.execute(
                        "INSERT INTO events.promoter (name, slug, instagram_url) VALUES " +
                            "('Gotobeat', 'gotobeat', 'https://www.instagram.com/gotobeatmusic/'), " +
                            "('Headline Concerts', 'headline-concerts', 'https://www.instagram.com/headlineconcertslive/'), " +
                            "('Stand in Front', 'stand-in-front', 'https://www.instagram.com/by_hand/')"
                    )
                }
                flyway(postgres, "385").migrate()

                val links = { table: String ->
                    rows(connection, "SELECT concat(slug, '|', instagram_url) FROM events.$table ORDER BY slug") { it.getString(1) }
                }
                links("venue") shouldContainExactly
                    listOf(
                        "club-ost|https://www.instagram.com/club_ost/",
                        "kantine-am-berghain|",
                        "lido|https://www.instagram.com/lidoberlin/",
                        "torte|https://www.instagram.com/by_hand/"
                    )
                links("promoter") shouldContainExactly
                    listOf(
                        "gotobeat|",
                        "headline-concerts|https://www.instagram.com/headline_concerts/",
                        "stand-in-front|https://www.instagram.com/by_hand/"
                    )
            }
        }
    }
}
