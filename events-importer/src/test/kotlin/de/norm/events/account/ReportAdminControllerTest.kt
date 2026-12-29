package de.norm.events.account

import de.norm.events.BaseControllerTest
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.http.MediaType
import org.springframework.r2dbc.core.await
import org.springframework.r2dbc.core.awaitSingle
import java.util.UUID

/** The operator's side of "Report a problem" (#4399, #5603, #5308): the queue of every kind, resolving it with a note, and the allowlist. */
class ReportAdminControllerTest : BaseControllerTest() {
    private var tonight = 0L
    private var later = 0L
    private var venue = 0L
    private var artist = 0L

    @BeforeEach
    fun seed() =
        runBlocking {
            sql("TRUNCATE TABLE accounts.session, accounts.account CASCADE")
            venue =
                id(
                    "INSERT INTO events.venue (name, slug, address, city, postal_code) " +
                        "VALUES ('Test Venue', 'test-venue', 'Somewhere 1', 'Berlin', '10999') RETURNING id"
                )
            val source =
                id(
                    "INSERT INTO events.event_source (venue_id, name, slug, url, source_type) " +
                        "VALUES ($venue, 'alpha', 'alpha', 'https://alpha.example', 'CASSIOPEIA') RETURNING id"
                )
            tonight = event(venue, source, "Tonight", "2026-11-02")
            later = event(venue, source, "Later", "2026-11-20")
            artist = id("INSERT INTO events.artist (name, slug) VALUES ('Ada', 'ada') RETURNING id")
            sql(
                "INSERT INTO accounts.account (id, email, locale, can_report) VALUES " +
                    "('00000000-0000-4000-8000-000000000001', 'one@example.de', 'de', true), " +
                    "('00000000-0000-4000-8000-000000000002', 'two@example.de', 'en', false)"
            )
            sql(
                "INSERT INTO accounts.report (account_id, kind, subject_id, problems, note) VALUES " +
                    "('00000000-0000-4000-8000-000000000001', 'venue', $venue, ARRAY ['ADDRESS'], 'Moved'), " +
                    "('00000000-0000-4000-8000-000000000001', 'event', $later, ARRAY ['TITLE'], NULL), " +
                    "('00000000-0000-4000-8000-000000000001', 'event', $tonight, ARRAY ['ARTISTS', 'OTHER'], 'Wrong DJ'), " +
                    "('00000000-0000-4000-8000-000000000002', 'event', $tonight, ARRAY ['DATE_TIME'], NULL), " +
                    "('00000000-0000-4000-8000-000000000002', 'artist', $artist, ARRAY ['WRONG_ACT'], NULL)"
            )
        }

    @Test
    fun `the queue holds one entry per subject, events by date first, and never names the reporter`() {
        webTestClient
            .get()
            .uri("/api/admin/reports")
            .exchange()
            .expectStatus()
            .isOk
            .expectBody()
            .jsonPath("$[*].slug")
            .isEqualTo(listOf("tonight", "later", "ada", "test-venue"))
            .jsonPath("$[*].kind")
            .isEqualTo(listOf("events", "events", "artists", "venues"))
            .jsonPath("$[0].name")
            .isEqualTo("Tonight")
            .jsonPath("$[3].name")
            .isEqualTo("Test Venue")
            .jsonPath("$[3].eventDate")
            .doesNotExist()
            .jsonPath("$[2].reports[0].problems")
            .isEqualTo(listOf("WRONG_ACT"))
            .jsonPath("$[0].sourceSlug")
            .isEqualTo("alpha")
            .jsonPath("$[0].venue")
            .isEqualTo("Test Venue")
            .jsonPath("$[0].reports.length()")
            .isEqualTo(2)
            .jsonPath("$[1].reports[0].problems")
            .isEqualTo(listOf("TITLE"))
            .jsonPath("$[*].reports[*].byOperator")
            .isEqualTo(List(5) { false })
            .consumeWith {
                val body = it.responseBody!!.decodeToString()
                body.contains("example.de") shouldBe false
                body.contains("00000000-0000-4000-8000-00000000000") shouldBe false
            }
    }

    @Test
    fun `a report by a listed operator account is byOperator, one by another account is not`() {
        val store = ReportAdminStore(databaseClient, ReportProperties(setOf(UUID.fromString("00000000-0000-4000-8000-000000000001"))))

        val rows = runBlocking { store.list() }

        rows.filter { it.byOperator }.map { it.kind to it.id }.toSet() shouldBe
            setOf(ReportSubject.VENUE to venue, ReportSubject.EVENT to later, ReportSubject.EVENT to tonight)
        rows.filterNot { it.byOperator }.map { it.kind to it.id } shouldBe listOf(ReportSubject.EVENT to tonight, ReportSubject.ARTIST to artist)
        ReportProperties(setOf(UUID.randomUUID())).toString().contains("-") shouldBe false
    }

    private fun resolve(query: String) =
        webTestClient
            .delete()
            .uri("/api/admin/reports?$query")
            .exchange()

    @Test
    fun `resolving a subject deletes its reports and no others, and eventId alone still names an event`() {
        resolve("kind=events&id=$tonight")
            .expectStatus()
            .isOk
            .expectBody()
            .jsonPath("$.resolved")
            .isEqualTo(2)
        resolve("kind=venues&id=$venue")
            .expectStatus()
            .isOk
            .expectBody()
            .jsonPath("$.resolved")
            .isEqualTo(1)
        resolve("eventId=$later")
            .expectStatus()
            .isOk
            .expectBody()
            .jsonPath("$.resolved")
            .isEqualTo(1)

        runBlocking { count("SELECT count(*) AS id FROM accounts.report") } shouldBe 1L
    }

    @Test
    fun `a resolve with an unknown kind, or with both forms, or with neither, is a 400`() {
        resolve("kind=festivals&id=1").expectStatus().isBadRequest
        resolve("kind=events&id=$tonight&eventId=$tonight").expectStatus().isBadRequest
        resolve("kind=events").expectStatus().isBadRequest
        resolve("").expectStatus().isBadRequest
    }

    private fun post(body: Any) =
        webTestClient
            .post()
            .uri("/api/admin/reports/resolve")
            .contentType(MediaType.APPLICATION_JSON)
            .bodyValue(body)
            .exchange()

    @Test
    fun `a resolve leaves each reporter one note with the page's name, the outcome and the reply`() {
        post(ResolveRequest("events", tonight, "unchanged", "  The DJ changed after the flyer.  "))
            .expectStatus()
            .isOk
            .expectBody()
            .jsonPath("$.resolved")
            .isEqualTo(2)
            .jsonPath("$.notified")
            .isEqualTo(2)

        runBlocking {
            count(
                "SELECT count(*) AS id FROM accounts.notification WHERE kind = 'report' AND about_kind = 'report' " +
                    "AND event_id IS NULL AND about_id = $tonight AND subject_kind = 'event' AND subject_title = 'Tonight' " +
                    "AND outcome = 'unchanged' AND reply = 'The DJ changed after the flyer.'"
            )
        } shouldBe 2L
        runBlocking { count("SELECT count(*) AS id FROM accounts.report WHERE kind = 'event' AND subject_id = $tonight") } shouldBe 0L
    }

    @Test
    fun `a resolve with no reply is fixed by default, and the old delete leaves the same note`() {
        post(mapOf("kind" to "venues", "id" to venue)).expectStatus().isOk
        resolve("kind=artists&id=$artist").expectStatus().isOk

        runBlocking {
            count(
                "SELECT count(*) AS id FROM accounts.notification WHERE outcome = 'fixed' AND reply IS NULL " +
                    "AND subject_title IN ('Test Venue', 'Ada')"
            )
        } shouldBe 2L
    }

    @Test
    fun `a resolve of an event the fix removed names the note after the title stored with the report`() {
        runBlocking {
            sql("UPDATE accounts.report SET subject_title = 'Tonight, listed twice' WHERE kind = 'event' AND subject_id = $tonight")
            sql("DELETE FROM events.event WHERE id = $tonight")
        }

        post(ResolveRequest("events", tonight))
            .expectStatus()
            .isOk
            .expectBody()
            .jsonPath("$.resolved")
            .isEqualTo(2)
            .jsonPath("$.notified")
            .isEqualTo(2)

        runBlocking {
            count(
                "SELECT count(*) AS id FROM accounts.notification WHERE kind = 'report' AND about_id = $tonight " +
                    "AND subject_title = 'Tonight, listed twice' AND outcome = 'fixed'"
            )
        } shouldBe 2L
    }

    @Test
    fun `a page that still exists names the note, not the title stored with the report`() {
        runBlocking { sql("UPDATE accounts.report SET subject_title = 'Ada (old name)' WHERE kind = 'artist'") }

        post(ResolveRequest("artists", artist)).expectStatus().isOk

        runBlocking { count("SELECT count(*) AS id FROM accounts.notification WHERE subject_title = 'Ada'") } shouldBe 1L
    }

    @Test
    fun `a resolve of a subject that is gone, with no stored title, deletes its reports and leaves no note`() {
        runBlocking { sql("DELETE FROM events.artist WHERE id = $artist") }

        post(ResolveRequest("artists", artist))
            .expectStatus()
            .isOk
            .expectBody()
            .jsonPath("$.resolved")
            .isEqualTo(1)
            .jsonPath("$.notified")
            .isEqualTo(0)
    }

    @Test
    fun `a resolve with an unknown outcome, an unknown kind or a reply over 500 characters is a 400, and deletes nothing`() {
        post(ResolveRequest("events", tonight, "maybe")).expectStatus().isBadRequest
        post(ResolveRequest("festivals", tonight)).expectStatus().isBadRequest
        post(ResolveRequest("events", tonight, "fixed", "x".repeat(MAX_REPLY + 1))).expectStatus().isBadRequest
        post(ResolveRequest("events", later, "fixed", "x".repeat(MAX_REPLY))).expectStatus().isOk

        runBlocking { count("SELECT count(*) AS id FROM accounts.report WHERE kind = 'event' AND subject_id = $tonight") } shouldBe 2L
    }

    @Test
    fun `the database refuses a report note with an event, or another note with an outcome`() {
        fun refused(statement: String) = runCatching { runBlocking { sql(statement) } }.isFailure

        val account = "'00000000-0000-4000-8000-000000000001'"
        refused(
            "INSERT INTO accounts.notification (account_id, event_id, kind, about_kind, about_id, subject_kind, subject_title, outcome) " +
                "VALUES ($account, $later, 'report', 'report', $later, 'event', 'Later', 'fixed')"
        ) shouldBe true
        refused(
            "INSERT INTO accounts.notification (account_id, event_id, kind, about_kind, about_id, outcome) " +
                "VALUES ($account, $later, 'new_date', 'venue', $venue, 'fixed')"
        ) shouldBe true
        refused(
            "INSERT INTO accounts.notification (account_id, kind, about_kind, about_id, subject_kind, subject_title, outcome) " +
                "VALUES ($account, 'report', 'report', $venue, 'venue', 'Test Venue', 'fixed')"
        ) shouldBe false
    }

    @Test
    fun `the cap exemption is set by address, the account list shows it, and an unknown address is a 404`() {
        fun put(
            email: String,
            exempt: Boolean
        ) = webTestClient
            .put()
            .uri("/api/admin/accounts/report-cap-exempt")
            .contentType(MediaType.APPLICATION_JSON)
            .bodyValue(ReportCapRequest(email, exempt))
            .exchange()

        put(" ONE@example.de ", true).expectStatus().isNoContent
        put("nobody@example.de", true).expectStatus().isNotFound

        runBlocking { count("SELECT count(*) AS id FROM accounts.account WHERE report_cap_exempt AND email = 'one@example.de'") } shouldBe 1L
        webTestClient
            .get()
            .uri("/api/admin/accounts")
            .exchange()
            .expectBody()
            .jsonPath("$[?(@.reportCapExempt == true)].email")
            .isEqualTo(listOf("one@example.de"))

        put("one@example.de", false).expectStatus().isNoContent
        runBlocking { count("SELECT count(*) AS id FROM accounts.account WHERE report_cap_exempt") } shouldBe 0L
    }

    @Test
    fun `the report flag is set by address, and an unknown address is a 404`() {
        fun put(
            email: String,
            enabled: Boolean
        ) = webTestClient
            .put()
            .uri("/api/admin/accounts/can-report")
            .contentType(MediaType.APPLICATION_JSON)
            .bodyValue(CanReportRequest(email, enabled))
            .exchange()

        put(" TWO@example.de ", true).expectStatus().isNoContent
        put("one@example.de", false).expectStatus().isNoContent
        put("nobody@example.de", true).expectStatus().isNotFound

        runBlocking { count("SELECT count(*) AS id FROM accounts.account WHERE can_report") } shouldBe 1L
        runBlocking { count("SELECT count(*) AS id FROM accounts.account WHERE can_report AND email = 'two@example.de'") } shouldBe 1L
    }

    @Test
    fun `the database takes every box of every kind, and refuses an unknown problem, an empty list and an unknown kind`() {
        fun refused(
            problems: String,
            kind: String = "event"
        ) = runCatching {
            runBlocking {
                sql(
                    "INSERT INTO accounts.report (account_id, kind, subject_id, problems) " +
                        "VALUES ('00000000-0000-4000-8000-000000000002', '$kind', $later, $problems)"
                )
            }
        }.isFailure

        refused("ARRAY ['PROMOTER', 'GENRE', 'EVENT_TYPE', 'FEATURES', 'TEXT', 'ON_IMAGE', 'TYPE_GENRE', 'DUPLICATE', 'QUESTION']") shouldBe false
        refused("ARRAY ['NAME', 'ADDRESS', 'LINKS', 'CLOSED', 'WRONG_ACT', 'IMAGE', 'NOT_A_PROMOTER']", "promoter") shouldBe false
        refused("ARRAY ['WEATHER']") shouldBe true
        refused("ARRAY []::text[]") shouldBe true
        refused("ARRAY ['NAME']", "festival") shouldBe true
    }

    private suspend fun event(
        venue: Long,
        source: Long,
        title: String,
        date: String
    ): Long =
        id(
            "INSERT INTO events.event (venue_id, event_source_id, title, event_type, slug, event_date, source_id) " +
                "VALUES ($venue, $source, '$title', 'CONCERT', '${title.lowercase()}', DATE '$date', 'alpha:$title') RETURNING id"
        )

    private suspend fun id(statement: String): Long =
        databaseClient
            .sql(statement)
            .map { row, _ -> row.get("id", Number::class.java)!!.toLong() }
            .awaitSingle()

    private suspend fun count(statement: String): Long = id(statement)

    private suspend fun sql(statement: String) = databaseClient.sql(statement).await()
}
