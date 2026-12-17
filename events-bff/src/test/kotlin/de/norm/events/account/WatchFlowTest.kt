package de.norm.events.account

import io.kotest.assertions.nondeterministic.eventually
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.system.CapturedOutput
import org.springframework.boot.test.system.OutputCaptureExtension
import org.springframework.r2dbc.core.await
import org.springframework.test.web.reactive.server.WebTestClient
import java.time.Duration
import java.time.Instant
import kotlin.time.Duration.Companion.seconds

/** Watching an act by its MusicBrainz id (#5214), end to end against a local MusicBrainz. */
@ExtendWith(OutputCaptureExtension::class)
class WatchFlowTest : MusicBrainzFlowBase() {
    @Autowired
    private lateinit var accounts: AccountStore

    @Autowired
    private lateinit var sessionRows: SessionStore

    private lateinit var session: String
    private lateinit var csrf: String

    @BeforeEach
    fun signIn() =
        runBlocking<Unit> {
            databaseClient.sql("TRUNCATE TABLE accounts.follow, accounts.session, accounts.account CASCADE").await()
            session = sessionFor("fan@example.org")
            csrf =
                webTestClient
                    .get()
                    .uri("/auth/csrf")
                    .exchange()
                    .returnResult(String::class.java)
                    .responseCookies
                    .getFirst(SessionSecurityContextRepository.CSRF_COOKIE)!!
                    .value
        }

    private suspend fun sessionFor(email: String): String {
        val now = Instant.now()
        val account = accounts.signIn(email, "en", now)
        val token = SecretTokens.next()
        sessionRows.createSession(SecretTokens.hash(token), account.id, now, now.plus(Duration.ofDays(1)))
        return token
    }

    private fun WebTestClient.RequestHeadersSpec<*>.signedIn(who: String = session): WebTestClient.RequestHeadersSpec<*> =
        cookie(SessionSecurityContextRepository.COOKIE, who)
            .cookie(SessionSecurityContextRepository.CSRF_COOKIE, csrf)
            .header("X-XSRF-TOKEN", csrf)

    private fun json(body: String) =
        MockResponse
            .Builder()
            .code(200)
            .addHeader("Content-Type", "application/json")
            .body(body)
            .build()

    private fun entity(
        id: String,
        name: String
    ) = json("""{"id":"$id","name":"$name","type":"Group","country":"DE","disambiguation":"Berlin trio"}""")

    private fun watch(
        mbid: String,
        who: String = session
    ) = webTestClient
        .put()
        .uri("/me/watches/$mbid")
        .signedIn(who)
        .exchange()

    private fun watches(who: String = session): List<WatchResponse> =
        webTestClient
            .get()
            .uri("/me/watches")
            .signedIn(who)
            .exchange()
            .expectStatus()
            .isOk
            .expectBodyList(WatchResponse::class.java)
            .returnResult()
            .responseBody!!

    private suspend fun exact(
        mbid: String,
        slug: String
    ): Long =
        insertArtist(slug.replaceFirstChar { it.uppercase() }, slug).also { id ->
            databaseClient.sql("UPDATE events.artist SET musicbrainz_match = 'EXACT', musicbrainz_id = '$mbid' WHERE id = $id").await()
        }

    @Test
    fun `every route needs a session`() {
        webTestClient
            .get()
            .uri("/me/musicbrainz/artists?q=moderat")
            .exchange()
            .expectStatus()
            .isUnauthorized
        webTestClient
            .get()
            .uri("/me/watches")
            .exchange()
            .expectStatus()
            .isUnauthorized
        requests() shouldBe 0
    }

    @Test
    fun `the picker lists candidates, and names the artist row that already carries one`(output: CapturedOutput) =
        runBlocking<Unit> {
            exact(KNOWN, "known")
            server.enqueue(json("""{"artists":[{"id":"$MODERAT","name":"Moderat"},{"id":"$KNOWN","name":"Known"}]}"""))

            webTestClient
                .get()
                .uri("/me/musicbrainz/artists?q=Moderat Secret")
                .signedIn()
                .exchange()
                .expectStatus()
                .isOk
                .expectBody()
                .jsonPath("$[0].mbid")
                .isEqualTo(MODERAT)
                .jsonPath("$[0].followSlug")
                .doesNotExist()
                .jsonPath("$[1].followSlug")
                .isEqualTo("known")

            // The term never reaches the log: neither the access line nor the call out. The access line is written in
            // `doFinally`, after the response the client already has, so wait for it before asserting what is absent.
            eventually(5.seconds) { output.out shouldContain "/api/me/musicbrainz/artists?[masked]" }
            output.out shouldNotContain "Secret"
        }

    @Test
    fun `refuses a term too short or too long, without asking MusicBrainz`() {
        listOf("ab", "x".repeat(101)).forEach { q ->
            webTestClient
                .get()
                .uri("/me/musicbrainz/artists?q=$q")
                .signedIn()
                .exchange()
                .expectStatus()
                .isBadRequest
        }
        requests() shouldBe 0
    }

    @Test
    fun `a watch takes its name from MusicBrainz, once, with the bell on`() =
        runBlocking<Unit> {
            server.enqueue(entity(MODERAT, "Moderat"))

            watch(MODERAT)
                .expectStatus()
                .isOk
                .expectBody(WatchOutcome::class.java)
                .isEqualTo(WatchOutcome("watch", null))
            watch(MODERAT).expectStatus().isOk

            watches().map { it.mbid to it.name to it.notify } shouldBe listOf(MODERAT to "Moderat" to "instant")
            requests() shouldBe 1
        }

    @Test
    fun `a merged id is stored as the id it was merged into`() =
        runBlocking<Unit> {
            server.enqueue(entity(MODERAT, "Moderat"))

            watch(OLD).expectStatus().isOk

            watches().map { it.mbid } shouldBe listOf(MODERAT)
        }

    @Test
    fun `watching an id an artist row carries follows that artist with the bell off, without asking MusicBrainz`() =
        runBlocking<Unit> {
            exact(KNOWN, "known")

            watch(KNOWN)
                .expectStatus()
                .isOk
                .expectBody(WatchOutcome::class.java)
                .isEqualTo(WatchOutcome("artist", "known"))

            watches().shouldBeEmpty()
            webTestClient
                .get()
                .uri("/me/follows/artist/known")
                .signedIn()
                .exchange()
                .expectBody(FollowState::class.java)
                .isEqualTo(FollowState(following = true, notify = "off"))
            requests() shouldBe 0
        }

    @Test
    fun `an unknown id is a 404, an unanswered MusicBrainz a 503, and a malformed id a 400`() {
        server.enqueue(MockResponse.Builder().code(404).build())
        // Two: the search retries one 503 (#5227), and an unconsumed answer would reach the next test on this shared server.
        server.enqueue(MockResponse.Builder().code(503).build())
        server.enqueue(MockResponse.Builder().code(503).build())

        watch(MODERAT).expectStatus().isNotFound
        watch(MODERAT).expectStatus().isEqualTo(503)
        watch("not-an-id").expectStatus().isBadRequest
        watches().shouldBeEmpty()
    }

    @Test
    fun `a watch counts toward the cap of follows`() =
        runBlocking<Unit> {
            val account = accounts.signIn("fan@example.org", "en", Instant.now())
            databaseClient
                .sql(
                    "INSERT INTO accounts.follow (account_id, kind, query, name) " +
                        "SELECT '${account.id}', 'search', 'q=' || n, 'search ' || n FROM generate_series(1, ${MAX_FOLLOWS}) n"
                ).await()
            server.enqueue(entity(MODERAT, "Moderat"))

            watch(MODERAT).expectStatus().isEqualTo(409)
        }

    @Test
    fun `an account removes only its own watch, and the export lists it`() =
        runBlocking<Unit> {
            server.enqueue(entity(MODERAT, "Moderat"))
            watch(MODERAT).expectStatus().isOk
            val other = sessionFor("other@example.org")

            webTestClient
                .delete()
                .uri("/me/watches/$MODERAT")
                .signedIn(other)
                .exchange()
                .expectStatus()
                .isNoContent
            watches().map { it.mbid } shouldBe listOf(MODERAT)

            webTestClient
                .get()
                .uri("/me/export")
                .signedIn()
                .exchange()
                .expectBody()
                .jsonPath("$.watches[0].mbid")
                .isEqualTo(MODERAT)

            webTestClient
                .delete()
                .uri("/me/watches/$MODERAT")
                .signedIn()
                .exchange()
                .expectStatus()
                .isNoContent
            watches().shouldBeEmpty()
        }
}
