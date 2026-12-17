package de.norm.events.account

import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import de.norm.events.BaseControllerTest
import de.norm.events.common.BERLIN
import de.norm.events.feed.EventCalendarIcs
import io.kotest.matchers.collections.shouldNotBeEmpty
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.r2dbc.core.await
import org.springframework.test.web.reactive.server.WebTestClient
import org.springframework.test.web.reactive.server.expectBody
import java.time.Duration
import java.time.Instant
import java.time.LocalDate

/** The private calendar feed of an account's RSVPs (#4023): the link's life, the feed, and the secret kept out of every log. */
class CalendarFeedFlowTest : BaseControllerTest() {
    @Autowired
    private lateinit var accounts: AccountStore

    @Autowired
    private lateinit var sessionRows: SessionStore

    @Autowired
    private lateinit var calendarTokens: CalendarTokenStore

    private lateinit var session: String
    private lateinit var csrf: String
    private val today: LocalDate = LocalDate.now(BERLIN)

    @BeforeEach
    fun signIn() =
        runBlocking {
            databaseClient
                .sql("TRUNCATE TABLE accounts.calendar_token, accounts.rsvp, accounts.session, accounts.one_time_token, accounts.account CASCADE")
                .await()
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
            val club = insertVenue("Club", "club")
            insertEvent(club, "Tonight", "tonight", today)
            insertEvent(club, "Last month", "last-month", today.minusDays(30))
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

    private fun WebTestClient.RequestHeadersSpec<*>.signedIn(who: String = session): WebTestClient.RequestHeadersSpec<*> =
        cookie(SessionSecurityContextRepository.COOKIE, who)
            .cookie(SessionSecurityContextRepository.CSRF_COOKIE, csrf)
            .header("X-XSRF-TOKEN", csrf)

    private fun rsvp(
        slug: String,
        who: String = session,
        status: String = "going"
    ) = webTestClient
        .put()
        .uri("/me/rsvps/$slug")
        .contentType(MediaType.APPLICATION_JSON)
        .bodyValue(RsvpRequest(status))
        .signedIn(who)
        .exchange()
        .expectStatus()
        .isNoContent

    private fun newLink(who: String = session): String =
        webTestClient
            .post()
            .uri("/me/calendar-token")
            .signedIn(who)
            .exchange()
            .expectStatus()
            .isOk
            .expectBody<CalendarTokenResponse>()
            .returnResult()
            .responseBody!!
            .token

    private fun link() =
        webTestClient
            .get()
            .uri("/me/calendar-token")
            .signedIn()
            .exchange()
            .expectStatus()
            .isOk
            .expectBody<CalendarTokenStatus>()
            .returnResult()
            .responseBody!!

    private fun feed(
        token: String,
        query: String = ""
    ) = webTestClient
        .get()
        .uri("/calendar/rsvps.ics?token=$token$query")
        .exchange()

    @Test
    fun `the feed lists the account's RSVPs, past and ahead, and no cache keeps it`() {
        rsvp("tonight")
        rsvp("last-month")
        val token = newLink()

        val body =
            feed(token)
                .expectStatus()
                .isOk
                .expectHeader()
                .valueEquals(HttpHeaders.CACHE_CONTROL, "no-store, private")
                .expectHeader()
                .contentTypeCompatibleWith(EventCalendarIcs.CONTENT_TYPE)
                .expectBody<String>()
                .returnResult()
                .responseBody!!

        body shouldContain "UID:${EventCalendarIcs.uid("tonight")}"
        body shouldContain "UID:${EventCalendarIcs.uid("last-month")}"
        body shouldNotContain "next-week"
        body shouldContain "My calendar"
    }

    @Test
    fun `an interested event is tentative, a going one carries no status`() {
        rsvp("tonight")
        rsvp("next-week", status = "interested")

        val body =
            feed(newLink())
                .expectBody<String>()
                .returnResult()
                .responseBody!!
        val entries = body.split("BEGIN:VEVENT").drop(1)

        entries.single { it.contains(EventCalendarIcs.uid("next-week")) } shouldContain "STATUS:TENTATIVE"
        entries.single { it.contains(EventCalendarIcs.uid("tonight")) } shouldNotContain "STATUS:"
    }

    @Test
    fun `another account's RSVPs never reach the feed`() {
        val other = runBlocking { sessionFor("other@example.org") }
        rsvp("next-week", other)
        rsvp("tonight")

        val body =
            feed(newLink())
                .expectBody<String>()
                .returnResult()
                .responseBody!!

        body shouldContain "tonight"
        body shouldNotContain "next-week"
    }

    @Test
    fun `a new link stops the old one at once, and turning it off stops both`() {
        val first = newLink()
        link().token shouldBe first
        val second = newLink()

        feed(first).expectStatus().isNotFound
        feed(second).expectStatus().isOk
        link().token shouldBe second

        webTestClient
            .delete()
            .uri("/me/calendar-token")
            .signedIn()
            .exchange()
            .expectStatus()
            .isNoContent
        feed(second).expectStatus().isNotFound
        link() shouldBe CalendarTokenStatus(createdAt = null, token = null)
    }

    @Test
    fun `a link made before its secret was kept answers its date and no token, and its feed still opens`() {
        val token = newLink()
        runBlocking { databaseClient.sql("UPDATE accounts.calendar_token SET token = NULL").await() }

        link().createdAt.shouldNotBeNull()
        link().token.shouldBeNull()
        feed(token).expectStatus().isOk
    }

    @Test
    fun `the link's routes need a session, and the feed refuses an unknown token or parameter`() {
        webTestClient
            .get()
            .uri("/me/calendar-token")
            .exchange()
            .expectStatus()
            .isUnauthorized
        feed("not-a-token").expectStatus().isNotFound
        feed(newLink(), "&from=2026-01-01").expectStatus().isBadRequest
        feed(newLink(), "&locale=fr").expectStatus().isBadRequest
    }

    @Test
    fun `the export names when the link was made, and deleting the account deletes it`() {
        val token = newLink()

        val export =
            webTestClient
                .get()
                .uri("/me/export")
                .signedIn()
                .exchange()
                .expectBody<String>()
                .returnResult()
                .responseBody!!
        export shouldContain "calendarLinkCreatedAt"
        export shouldNotContain token

        webTestClient
            .delete()
            .uri("/me")
            .signedIn()
            .exchange()
            .expectStatus()
            .is2xxSuccessful
        runBlocking { calendarTokens.accountFor(SecretTokens.hash(token)) }.shouldBeNull()
        feed(token).expectStatus().isNotFound
    }

    @Test
    fun `the token reaches no log line, whatever the answer`() {
        val root = LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME) as Logger
        val appender = ListAppender<ILoggingEvent>().apply { start() }
        val token = newLink()
        root.addAppender(appender)
        try {
            feed(token).expectStatus().isOk
            feed(token, "&locale=fr").expectStatus().isBadRequest
            feed("$token-revoked").expectStatus().isNotFound
            link().token shouldBe token
        } finally {
            root.detachAppender(appender)
            appender.stop()
        }

        appender.list.shouldNotBeEmpty()
        appender.list.forEach { event ->
            event.formattedMessage shouldNotContain token
            event.keyValuePairs?.forEach { it.value?.toString().orEmpty() shouldNotContain token }
            event.mdcPropertyMap.values.forEach { it shouldNotContain token }
        }
        appender.list.count { it.formattedMessage.startsWith("/api/calendar/rsvps.ics?[masked]") } shouldBe 3
    }
}
