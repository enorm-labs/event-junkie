package de.norm.events.event

import de.norm.events.BaseControllerTest
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.springframework.test.web.reactive.server.WebTestClient
import org.springframework.test.web.reactive.server.expectBody
import java.time.LocalDate
import java.time.LocalTime
import java.util.Optional

/** The end time through the admin API (#7550): set, moved past midnight, kept on a run, cleared, and pinned without the date (#8012). */
class EventEndTimeTest : BaseControllerTest() {
    private val newYearsEve = LocalDate.of(2026, 12, 31)

    @Test
    fun `PATCH sets an end before the start on the next day, pins the end time alone, and changes no other field`() {
        val created = createEvent("test:end-time-overnight", startTime = LocalTime.of(21, 0))
        // The stored row, not the POST answer: Postgres keeps microseconds, and a Linux clock gives nanoseconds.
        val before = webTestClient.getAdminEvent(created.id)

        patch(created.id, """{"endTime":"01:00"}""").expectStatus().isOk

        webTestClient.getAdminEvent(created.id).also {
            it.endTime shouldBe LocalTime.of(1, 0)
            it.endDate shouldBe newYearsEve.plusDays(1)
            it.pinnedFields shouldBe listOf("endTime")
            it shouldBe before.copy(endDate = it.endDate, endTime = it.endTime, pinnedFields = it.pinnedFields, updatedAt = it.updatedAt)
        }
    }

    @Test
    fun `PATCH keeps an end after the start on the start day, and an event without a start on its day`() {
        val evening = createEvent("test:end-time-evening", startTime = LocalTime.of(20, 0))
        patch(evening.id, """{"endTime":"23:00"}""").expectStatus().isOk
        webTestClient.getAdminEvent(evening.id).also {
            it.endDate shouldBe newYearsEve
            it.endTime shouldBe LocalTime.of(23, 0)
        }

        val untimed = createEvent("test:end-time-untimed", startTime = null)
        patch(untimed.id, """{"endTime":"01:00"}""").expectStatus().isOk
        webTestClient.getAdminEvent(untimed.id).endDate shouldBe newYearsEve
    }

    @Test
    fun `PATCH reads the doors of an event without a start, and a repeated end time moves and pins a wrong last day`() {
        val doorsOnly = createEvent("test:end-time-doors", startTime = null)
        patch(doorsOnly.id, """{"endTime":"06:00"}""").expectStatus().isOk
        webTestClient
            .delete()
            .uri("/api/admin/events/${doorsOnly.id}/pins/endTime")
            .exchange()
            .expectStatus()
            .is2xxSuccessful
        patch(doorsOnly.id, """{"doorsTime":"23:59"}""").expectStatus().isOk
        webTestClient.getAdminEvent(doorsOnly.id).endDate shouldBe newYearsEve

        patch(doorsOnly.id, """{"endTime":"06:00"}""").expectStatus().isOk

        webTestClient.getAdminEvent(doorsOnly.id).also {
            it.endDate shouldBe newYearsEve.plusDays(1)
            it.pinnedFields shouldBe listOf("doorsTime", "endTime")
        }
    }

    @Test
    fun `PATCH of the last day pins the date, and not the end time it clears`() {
        val created = createEvent("test:end-time-last-day", startTime = LocalTime.of(21, 0))
        patch(created.id, """{"endTime":"01:00"}""").expectStatus().isOk
        webTestClient
            .delete()
            .uri("/api/admin/events/${created.id}/pins/endTime")
            .exchange()
            .expectStatus()
            .is2xxSuccessful

        patch(created.id, """{"endDate":"${newYearsEve.plusDays(3)}"}""").expectStatus().isOk

        webTestClient.getAdminEvent(created.id).also {
            it.endTime shouldBe null
            it.pinnedFields shouldBe listOf("eventDate")
        }
    }

    @Test
    fun `PATCH sets the end time on the last day of a run, alone or with the end date`() {
        val created = createEvent("test:end-time-run", startTime = LocalTime.of(21, 0))
        val lastDay = newYearsEve.plusDays(3)

        patch(created.id, """{"endDate":"$lastDay"}""").expectStatus().isOk
        patch(created.id, """{"endTime":"18:00"}""").expectStatus().isOk
        webTestClient.getAdminEvent(created.id).also {
            it.endDate shouldBe lastDay
            it.endTime shouldBe LocalTime.of(18, 0)
        }

        patch(created.id, """{"endDate":"${lastDay.plusDays(1)}","endTime":"06:00"}""").expectStatus().isOk
        webTestClient.getAdminEvent(created.id).also {
            it.endDate shouldBe lastDay.plusDays(1)
            it.endTime shouldBe LocalTime.of(6, 0)
        }
    }

    @Test
    fun `PATCH clears the end time with null and keeps the end day, and refuses an end time with a cleared end day`() {
        val created = createEvent("test:end-time-clear", startTime = LocalTime.of(21, 0))
        patch(created.id, """{"endTime":"01:00"}""").expectStatus().isOk

        patch(created.id, """{"endTime":null}""").expectStatus().isOk
        webTestClient.getAdminEvent(created.id).also {
            it.endTime shouldBe null
            it.endDate shouldBe newYearsEve.plusDays(1)
        }

        patch(created.id, """{"endDate":null,"endTime":"02:00"}""").expectStatus().isBadRequest
        webTestClient.getAdminEvent(created.id).endTime shouldBe null
    }

    @Test
    fun `PATCH reads endTime in expect, and a dry run answers the end and stores nothing`() {
        val created = createEvent("test:end-time-expect", startTime = LocalTime.of(21, 0))
        val uri = "/api/admin/events/${created.id}"

        val dryRun =
            patchFor("$uri?dryRun=true", """{"endTime":"01:00","expect":{"endTime":null}}""")
        dryRun.endTime shouldBe LocalTime.of(1, 0)
        dryRun.pinnedFields shouldBe listOf("endTime")
        webTestClient.getAdminEvent(created.id).also {
            it.endTime shouldBe null
            it.pinnedFields shouldBe emptyList()
        }

        patch(created.id, """{"endTime":"01:00","expect":{"endTime":null}}""").expectStatus().isOk
        patch(created.id, """{"endTime":"02:00","expect":{"endTime":null}}""").expectStatus().isEqualTo(409)
        webTestClient.getAdminEvent(created.id).endTime shouldBe LocalTime.of(1, 0)
    }

    @Test
    fun `POST stores an end time, and PUT keeps it when left out`() {
        val venue = createVenue("End Time Square")
        val request = EventRequestFixtures.create(venueId = venue.id, sourceId = "test:end-time-post", eventDate = newYearsEve, startTime = LocalTime.of(21, 0))
        val created =
            webTestClient
                .post()
                .uri("/api/admin/events")
                .bodyValue(request.copy(endTime = Optional.of(LocalTime.of(1, 0))))
                .exchange()
                .expectStatus()
                .isCreated
                .expectBody<EventResponse>()
                .returnResult()
                .responseBody!!
        created.endDate shouldBe newYearsEve.plusDays(1)
        created.endTime shouldBe LocalTime.of(1, 0)

        webTestClient.putAdminEvent(created.id, request.copy(title = "Edited")).endTime shouldBe LocalTime.of(1, 0)
    }

    private fun patch(
        id: Long,
        body: String
    ): WebTestClient.ResponseSpec =
        webTestClient
            .patch()
            .uri("/api/admin/events/$id")
            .bodyValue(body)
            .header("Content-Type", "application/json")
            .exchange()

    private fun patchFor(
        uri: String,
        body: String
    ): EventResponse =
        webTestClient
            .patch()
            .uri(uri)
            .bodyValue(body)
            .header("Content-Type", "application/json")
            .exchange()
            .expectStatus()
            .isOk
            .expectBody<EventResponse>()
            .returnResult()
            .responseBody!!

    private fun createEvent(
        sourceId: String,
        startTime: LocalTime?
    ): EventResponse {
        val venue = createVenue(sourceId)
        return webTestClient
            .post()
            .uri("/api/admin/events")
            .bodyValue(EventRequestFixtures.create(venueId = venue.id, sourceId = sourceId, eventDate = newYearsEve, startTime = startTime))
            .exchange()
            .expectStatus()
            .isCreated
            .expectBody<EventResponse>()
            .returnResult()
            .responseBody!!
    }
}
