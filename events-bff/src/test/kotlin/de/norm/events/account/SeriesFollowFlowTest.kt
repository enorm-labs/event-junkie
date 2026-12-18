package de.norm.events.account

import de.norm.events.BaseControllerTest
import de.norm.events.common.BERLIN
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.reactor.awaitSingle
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.r2dbc.core.await
import org.springframework.test.web.reactive.server.WebTestClient
import java.time.Duration
import java.time.Instant
import java.time.LocalDate

/** Following a recurring night by one of its dates (#6935). */
class SeriesFollowFlowTest : BaseControllerTest() {
    @Autowired
    private lateinit var accounts: AccountStore

    @Autowired
    private lateinit var sessionRows: SessionStore

    @Autowired
    private lateinit var follows: FollowStore

    private lateinit var session: String
    private lateinit var csrf: String
    private val today: LocalDate = LocalDate.now(BERLIN)
    private var orwo = 0L

    @BeforeEach
    fun signIn() =
        runBlocking {
            databaseClient.sql("TRUNCATE TABLE accounts.follow, accounts.session, accounts.account CASCADE").await()
            val now = Instant.now()
            val account = accounts.signIn("fan@example.org", "en", now)
            session = SecretTokens.next()
            sessionRows.createSession(SecretTokens.hash(session), account.id, now, now.plus(Duration.ofDays(1)))
            csrf =
                webTestClient
                    .get()
                    .uri("/auth/csrf")
                    .exchange()
                    .returnResult(String::class.java)
                    .responseCookies
                    .getFirst(SessionSecurityContextRepository.CSRF_COOKIE)!!
                    .value
            orwo = insertVenue("ORWOhaus", "orwohaus")
            listOf(0L, 14L, 28L).forEach { insertEvent(orwo, "Jamsession mit Trio $it", "jam-$it", today.plusDays(it + 1)) }
        }

    private fun WebTestClient.RequestHeadersSpec<*>.signedIn(): WebTestClient.RequestHeadersSpec<*> =
        cookie(SessionSecurityContextRepository.COOKIE, session)
            .cookie(SessionSecurityContextRepository.CSRF_COOKIE, csrf)
            .header("X-XSRF-TOKEN", csrf)

    private fun put(path: String) =
        webTestClient
            .put()
            .uri(path)
            .signedIn()
            .exchange()

    private fun delete(path: String) =
        webTestClient
            .delete()
            .uri(path)
            .signedIn()
            .exchange()

    private fun get(path: String) =
        webTestClient
            .get()
            .uri(path)
            .signedIn()
            .exchange()

    @Test
    fun `follows a night by any of its dates, once, lists it with its next date, and unfollows it`() {
        put("/me/series/jam-14").expectStatus().isNoContent
        put("/me/series/jam-0").expectStatus().isNoContent

        get("/me/series")
            .expectStatus()
            .isOk
            .expectBody()
            .jsonPath("$.length()")
            .isEqualTo(1)
            .jsonPath("$[0].name")
            .isEqualTo("Jamsession mit Trio 14")
            .jsonPath("$[0].venueSlug")
            .isEqualTo("orwohaus")
            .jsonPath("$[0].nextSlug")
            .isEqualTo("jam-0")
            .jsonPath("$[0].notify")
            .isEqualTo("off")
        get("/me/series/jam-28").expectBody().jsonPath("$.following").isEqualTo(true)

        delete("/me/series/jam-28").expectStatus().isNoContent
        get("/me/series/jam-0").expectBody().jsonPath("$.following").isEqualTo(false)
    }

    @Test
    fun `follows two nights at one venue`() {
        runBlocking { listOf(3L, 10L, 17L).forEach { insertEvent(orwo, "Techno Tuesday", "techno-$it", today.plusDays(it)) } }

        put("/me/series/jam-0").expectStatus().isNoContent
        put("/me/series/techno-3").expectStatus().isNoContent

        get("/me/series").expectBody().jsonPath("$.length()").isEqualTo(2)
    }

    @Test
    fun `refuses a one-off, a run of nights, a show and an unknown event`() {
        runBlocking {
            insertEvent(orwo, "Loreen", "one-off", today.plusDays(4))
            listOf(0L, 1L, 2L).forEach { insertEvent(orwo, "Festival Weekend", "run-$it", today.plusDays(it + 2)) }
            listOf(0L, 7L, 14L).forEach { insertEvent(orwo, "Fräulein Else", "else-$it", today.plusDays(it + 1), eventType = "SHOW") }
        }

        listOf("one-off", "run-0", "else-0", "nothing-here").forEach { put("/me/series/$it").expectStatus().isNotFound }
        get("/me/series").expectBody().jsonPath("$.length()").isEqualTo(0)
    }

    @Test
    fun `turns the bell on and off, and refuses it for a night not followed`() {
        put("/me/series/jam-0").expectStatus().isNoContent

        webTestClient
            .put()
            .uri("/me/series/jam-0/notify")
            .contentType(MediaType.APPLICATION_JSON)
            .bodyValue(NotifyRequest("instant"))
            .signedIn()
            .exchange()
            .expectStatus()
            .isNoContent
        get("/me/series/jam-14").expectBody().jsonPath("$.notify").isEqualTo("instant")

        delete("/me/series/jam-0").expectStatus().isNoContent
        webTestClient
            .put()
            .uri("/me/series/jam-0/notify")
            .contentType(MediaType.APPLICATION_JSON)
            .bodyValue(NotifyRequest("instant"))
            .signedIn()
            .exchange()
            .expectStatus()
            .isNotFound
    }

    @Test
    fun `the following feed holds the night's dates and not the venue's other events`() {
        runBlocking { insertEvent(orwo, "Loreen", "one-off", today.plusDays(4)) }
        put("/me/series/jam-0").expectStatus().isNoContent

        get("/me/following")
            .expectStatus()
            .isOk
            .expectBody()
            .jsonPath("$.content[*].slug")
            .isEqualTo(listOf("jam-0", "jam-14", "jam-28"))
    }

    @Test
    fun `keeps the follow while the night pauses, and drops it with its venue`() =
        runBlocking<Unit> {
            put("/me/series/jam-0").expectStatus().isNoContent
            databaseClient.sql("UPDATE events.event SET status = 'CANCELLED' WHERE venue_id = $orwo").await()

            follows.deleteOrphans() shouldBe 0
            get("/me/series").expectBody().jsonPath("$[0].nextSlug").doesNotExist()

            databaseClient.sql("DELETE FROM events.event WHERE venue_id = $orwo").await()
            databaseClient.sql("DELETE FROM events.venue WHERE id = $orwo").await()
            follows.deleteOrphans() shouldBe 1
        }

    @Test
    fun `the list's id unfollows and rings a night with no upcoming date, and an unknown id is 404`() =
        runBlocking<Unit> {
            put("/me/series/jam-0").expectStatus().isNoContent
            databaseClient.sql("UPDATE events.event SET status = 'CANCELLED' WHERE venue_id = $orwo").await()
            val id =
                databaseClient
                    .sql("SELECT id::text AS id FROM accounts.follow WHERE kind = 'series'")
                    .map { row -> row.get("id", String::class.java)!! }
                    .one()
                    .awaitSingle()
            get("/me/series").expectBody().jsonPath("$[0].id").isEqualTo(id)

            webTestClient
                .put()
                .uri("/me/series-follows/$id/notify")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(NotifyRequest("instant"))
                .signedIn()
                .exchange()
                .expectStatus()
                .isNoContent
            get("/me/series").expectBody().jsonPath("$[0].notify").isEqualTo("instant")

            webTestClient
                .put()
                .uri("/me/series-follows/00000000-0000-4000-8000-000000000000/notify")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(NotifyRequest("off"))
                .signedIn()
                .exchange()
                .expectStatus()
                .isNotFound

            delete("/me/series-follows/$id").expectStatus().isNoContent
            get("/me/series").expectBody().jsonPath("$.length()").isEqualTo(0)
        }

    @Test
    fun `a signed-out visitor gets 401`() {
        webTestClient
            .get()
            .uri("/me/series")
            .exchange()
            .expectStatus()
            .isUnauthorized
    }
}
