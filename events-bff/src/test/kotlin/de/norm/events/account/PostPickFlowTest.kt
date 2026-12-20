package de.norm.events.account

import de.norm.events.BaseControllerTest
import de.norm.events.common.BERLIN
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpMethod
import org.springframework.r2dbc.core.await
import org.springframework.test.web.reactive.server.WebTestClient
import java.time.Duration
import java.time.Instant
import java.time.LocalDate

/** The picks for the Instagram posts: the allowlist, add and remove, and the purge of a pick whose event is gone. */
class PostPickFlowTest : BaseControllerTest() {
    @Autowired
    private lateinit var accounts: AccountStore

    @Autowired
    private lateinit var sessionRows: SessionStore

    @Autowired
    private lateinit var picks: PostPickStore

    private lateinit var operator: String
    private lateinit var fan: String
    private lateinit var csrf: String

    @BeforeEach
    fun seed() =
        runBlocking {
            databaseClient.sql("TRUNCATE TABLE accounts.session, accounts.one_time_token, accounts.account, accounts.post_pick CASCADE").await()
            operator = sessionFor("operator@example.org")
            fan = sessionFor("fan@example.org")
            databaseClient.sql("UPDATE accounts.account SET can_pick_posts = true WHERE email = 'operator@example.org'").await()
            csrf =
                webTestClient
                    .get()
                    .uri("/auth/csrf")
                    .exchange()
                    .returnResult(String::class.java)
                    .responseCookies
                    .getFirst(SessionSecurityContextRepository.CSRF_COOKIE)!!
                    .value
            val club = insertVenue("Club", "club")
            val today = LocalDate.now(BERLIN)
            insertEvent(club, "Tonight", "tonight", today)
            insertEvent(club, "Next week", "next-week", today.plusDays(7))
            Unit
        }

    private suspend fun sessionFor(email: String): String {
        val now = Instant.now()
        val account = accounts.signIn(email, "en", now)
        val token = SecretTokens.next()
        sessionRows.createSession(SecretTokens.hash(token), account.id, now, now.plus(Duration.ofDays(1)))
        return token
    }

    private fun call(
        method: HttpMethod,
        path: String,
        who: String = operator
    ): WebTestClient.ResponseSpec =
        webTestClient
            .method(method)
            .uri(path)
            .cookie(SessionSecurityContextRepository.COOKIE, who)
            .cookie(SessionSecurityContextRepository.CSRF_COOKIE, csrf)
            .header("X-XSRF-TOKEN", csrf)
            .exchange()

    private fun picked(): List<String> = runBlocking { picks.slugs() }

    @Test
    fun `an event is picked once, listed by date and removed, and the list is never cached`() {
        call(HttpMethod.PUT, "/me/post-picks/next-week").expectStatus().isNoContent
        call(HttpMethod.PUT, "/me/post-picks/tonight").expectStatus().isNoContent
        call(HttpMethod.PUT, "/me/post-picks/tonight").expectStatus().isNoContent

        call(HttpMethod.GET, "/me/post-picks")
            .expectHeader()
            .valueEquals(HttpHeaders.CACHE_CONTROL, "private, no-store")
            .expectBody()
            .jsonPath("$")
            .isEqualTo(listOf("tonight", "next-week"))

        call(HttpMethod.DELETE, "/me/post-picks/tonight").expectStatus().isNoContent
        call(HttpMethod.DELETE, "/me/post-picks/tonight").expectStatus().isNoContent
        picked() shouldBe listOf("next-week")
    }

    @Test
    fun `an account without the flag is refused everywhere and sees that it has none`() {
        call(HttpMethod.PUT, "/me/post-picks/tonight").expectStatus().isNoContent

        call(HttpMethod.GET, "/me/post-picks", fan).expectStatus().isForbidden
        call(HttpMethod.PUT, "/me/post-picks/next-week", fan).expectStatus().isForbidden
        call(HttpMethod.DELETE, "/me/post-picks/tonight", fan).expectStatus().isForbidden
        picked() shouldBe listOf("tonight")

        call(HttpMethod.GET, "/me", fan).expectBody().jsonPath("$.canPickPosts").isEqualTo(false)
        call(HttpMethod.GET, "/me").expectBody().jsonPath("$.canPickPosts").isEqualTo(true)
    }

    @Test
    fun `an unknown event is a 404`() {
        call(HttpMethod.PUT, "/me/post-picks/nothing-here").expectStatus().isNotFound
        call(HttpMethod.DELETE, "/me/post-picks/nothing-here").expectStatus().isNotFound
    }

    @Test
    fun `a pick whose event is gone is purged`() {
        call(HttpMethod.PUT, "/me/post-picks/tonight").expectStatus().isNoContent
        call(HttpMethod.PUT, "/me/post-picks/next-week").expectStatus().isNoContent

        runBlocking {
            databaseClient.sql("DELETE FROM events.event WHERE slug = 'next-week'").await()
            picks.deleteOrphans() shouldBe 1L
        }
        picked() shouldBe listOf("tonight")
    }
}
