package de.norm.events.account

import de.norm.events.BaseControllerTest
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.http.MediaType
import org.springframework.r2dbc.core.await

/** The operator's side of the Instagram picks: the list `scripts/post-picks.py` reads, and who may pick them or set "Our pick". */
class PostPickAdminControllerTest : BaseControllerTest() {
    @BeforeEach
    fun seed() =
        runBlocking {
            listOf(
                "TRUNCATE TABLE accounts.session, accounts.account, accounts.post_pick CASCADE",
                "INSERT INTO events.venue (name, slug, address, city, postal_code) VALUES ('Test Venue', 'test-venue', 'Somewhere 1', 'Berlin', '10999')",
                "INSERT INTO events.event_source (venue_id, name, slug, url, source_type) " +
                    "SELECT id, 'alpha', 'alpha', 'https://alpha.example', 'CASSIOPEIA' FROM events.venue WHERE slug = 'test-venue'",
                "INSERT INTO events.event (venue_id, event_source_id, title, event_type, slug, event_date, source_id) " +
                    "SELECT s.venue_id, s.id, e.title, 'CONCERT', e.slug, e.day, e.slug FROM events.event_source s, " +
                    "(VALUES ('Past', 'past', DATE '2026-11-01'), ('Later', 'later', DATE '2026-11-20'), " +
                    "('Soon', 'soon', DATE '2026-11-02'), ('Unpicked', 'unpicked', DATE '2026-11-03')) AS e (title, slug, day) WHERE s.slug = 'alpha'",
                "INSERT INTO accounts.post_pick (event_id) SELECT id FROM events.event WHERE slug <> 'unpicked'",
                "INSERT INTO accounts.account (email, locale) VALUES ('one@example.de', 'de'), ('two@example.de', 'en')"
            ).forEach { databaseClient.sql(it).await() }
        }

    @Test
    fun `the picks are listed by date from the day asked for`() {
        webTestClient
            .get()
            .uri("/api/admin/post-picks?from=2026-11-02")
            .exchange()
            .expectStatus()
            .isOk
            .expectBody()
            .jsonPath("$[*].slug")
            .isEqualTo(listOf("soon", "later"))
            .jsonPath("$[0].title")
            .isEqualTo("Soon")
            .jsonPath("$[0].eventDate")
            .isEqualTo("2026-11-02")
            .jsonPath("$[0].venue")
            .isEqualTo("Test Venue")
    }

    @Test
    fun `the flag is set by address, the account list shows it, and an unknown address is a 404`() {
        fun put(
            email: String,
            enabled: Boolean
        ) = webTestClient
            .put()
            .uri("/api/admin/accounts/can-pick-posts")
            .contentType(MediaType.APPLICATION_JSON)
            .bodyValue(CanPickPostsRequest(email, enabled))
            .exchange()

        fun allowed(expected: List<String>) =
            webTestClient
                .get()
                .uri("/api/admin/accounts")
                .exchange()
                .expectBody()
                .jsonPath("$[?(@.canPickPosts == true)].email")
                .isEqualTo(expected)

        allowed(emptyList())
        put(" ONE@example.de ", true).expectStatus().isNoContent
        put("nobody@example.de", true).expectStatus().isNotFound
        allowed(listOf("one@example.de"))

        put("one@example.de", false).expectStatus().isNoContent
        allowed(emptyList())
    }

    @Test
    fun `the our-pick flag is set apart from the post flag, and an unknown address is a 404`() {
        fun put(
            email: String,
            enabled: Boolean
        ) = webTestClient
            .put()
            .uri("/api/admin/accounts/can-pick-featured")
            .contentType(MediaType.APPLICATION_JSON)
            .bodyValue(CanPickFeaturedRequest(email, enabled))
            .exchange()

        fun accounts() =
            webTestClient
                .get()
                .uri("/api/admin/accounts")
                .exchange()
                .expectBody()

        put(" TWO@example.de ", true).expectStatus().isNoContent
        put("nobody@example.de", true).expectStatus().isNotFound
        accounts()
            .jsonPath("$[?(@.canPickFeatured == true)].email")
            .isEqualTo(listOf("two@example.de"))
            .jsonPath("$[?(@.canPickPosts == true)].email")
            .isEqualTo(emptyList<String>())

        put("two@example.de", false).expectStatus().isNoContent
        accounts().jsonPath("$[?(@.canPickFeatured == true)].email").isEqualTo(emptyList<String>())
    }
}
