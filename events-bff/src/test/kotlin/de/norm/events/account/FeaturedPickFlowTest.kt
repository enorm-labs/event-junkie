package de.norm.events.account

import de.norm.events.BaseControllerTest
import de.norm.events.common.BERLIN
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.HttpMethod
import org.springframework.r2dbc.core.await
import org.springframework.r2dbc.core.awaitSingle
import org.springframework.test.web.reactive.server.WebTestClient
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZonedDateTime
import java.util.Optional

/** "Our pick" from the event page (#7025): the allowlist, set until the end of the last day, clear, and a past event. */
class FeaturedPickFlowTest : BaseControllerTest() {
    @Autowired
    private lateinit var accounts: AccountStore

    @Autowired
    private lateinit var sessionRows: SessionStore

    private lateinit var operator: String
    private lateinit var fan: String
    private lateinit var csrf: String
    private val today = LocalDate.now(BERLIN)

    @BeforeEach
    fun seed() =
        runBlocking {
            databaseClient.sql("TRUNCATE TABLE accounts.session, accounts.one_time_token, accounts.account CASCADE").await()
            operator = sessionFor("operator@example.org")
            fan = sessionFor("fan@example.org")
            databaseClient.sql("UPDATE accounts.account SET can_pick_featured = true WHERE email = 'operator@example.org'").await()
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
            insertEvent(club, "Tonight", "tonight", today)
            insertEvent(club, "Festival", "festival", today.plusDays(2), endDate = today.plusDays(4))
            insertEvent(club, "Yesterday", "yesterday", today.minusDays(1))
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

    private fun until(slug: String): Instant? =
        runBlocking {
            databaseClient
                .sql("SELECT featured_until FROM events.event WHERE slug = :slug")
                .bind("slug", slug)
                .map { row -> Optional.ofNullable(row.get("featured_until", Instant::class.java)) }
                .awaitSingle()
                .orElse(null)
        }

    private fun midnightAfter(day: LocalDate): Instant = ZonedDateTime.of(day.plusDays(1).atStartOfDay(), BERLIN).toInstant()

    @Test
    fun `a pick lasts until the end of the last day, the badge follows, and clearing it ends it`() {
        call(HttpMethod.PUT, "/me/featured-picks/festival").expectStatus().isNoContent
        call(HttpMethod.PUT, "/me/featured-picks/tonight").expectStatus().isNoContent

        until("festival") shouldBe midnightAfter(today.plusDays(4))
        until("tonight") shouldBe midnightAfter(today)
        webTestClient
            .get()
            .uri("/events/tonight")
            .exchange()
            .expectBody()
            .jsonPath("$.featured")
            .isEqualTo(true)

        call(HttpMethod.DELETE, "/me/featured-picks/tonight").expectStatus().isNoContent
        call(HttpMethod.DELETE, "/me/featured-picks/tonight").expectStatus().isNoContent
        until("tonight") shouldBe null
        until("festival") shouldBe midnightAfter(today.plusDays(4))
    }

    @Test
    fun `the allowed account reads the stored pick while the public answer is still the cached one`() {
        publicFeatured("tonight", false)
        stored("tonight", false)

        call(HttpMethod.PUT, "/me/featured-picks/tonight").expectStatus().isNoContent
        publicFeatured("tonight", false)
        stored("tonight", true)

        call(HttpMethod.DELETE, "/me/featured-picks/tonight").expectStatus().isNoContent
        stored("tonight", false)
    }

    @Test
    fun `a pick whose end has passed reads as none`() {
        runBlocking {
            databaseClient.sql("UPDATE events.event SET featured_until = now() - interval '1 minute' WHERE slug = 'tonight'").await()
        }
        stored("tonight", false)
    }

    private fun publicFeatured(
        slug: String,
        expected: Boolean
    ) {
        webTestClient
            .get()
            .uri("/events/$slug")
            .exchange()
            .expectBody()
            .jsonPath("$.featured")
            .isEqualTo(expected)
    }

    private fun stored(
        slug: String,
        expected: Boolean
    ) {
        call(HttpMethod.GET, "/me/featured-picks/$slug")
            .expectStatus()
            .isOk
            .expectHeader()
            .valueEquals("Cache-Control", "private, no-store")
            .expectBody()
            .jsonPath("$.featured")
            .isEqualTo(expected)
    }

    @Test
    fun `an account without the flag is refused and sees that it has none`() {
        call(HttpMethod.PUT, "/me/featured-picks/tonight", fan).expectStatus().isForbidden
        call(HttpMethod.PUT, "/me/featured-picks/tonight").expectStatus().isNoContent
        call(HttpMethod.DELETE, "/me/featured-picks/tonight", fan).expectStatus().isForbidden
        call(HttpMethod.GET, "/me/featured-picks/tonight", fan).expectStatus().isForbidden
        until("tonight") shouldBe midnightAfter(today)

        call(HttpMethod.GET, "/me", fan).expectBody().jsonPath("$.canPickFeatured").isEqualTo(false)
        call(HttpMethod.GET, "/me").expectBody().jsonPath("$.canPickFeatured").isEqualTo(true)
    }

    @Test
    fun `an event that is over is a 409 and keeps its pick, and an unknown one is a 404`() {
        call(HttpMethod.PUT, "/me/featured-picks/yesterday").expectStatus().isEqualTo(409)
        until("yesterday") shouldBe null

        call(HttpMethod.PUT, "/me/featured-picks/nothing-here").expectStatus().isNotFound
        call(HttpMethod.DELETE, "/me/featured-picks/nothing-here").expectStatus().isNotFound
        call(HttpMethod.GET, "/me/featured-picks/nothing-here").expectStatus().isNotFound
    }
}
