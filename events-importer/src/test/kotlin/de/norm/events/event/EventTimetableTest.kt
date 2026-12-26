package de.norm.events.event

import de.norm.events.BaseControllerTest
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.springframework.test.web.reactive.server.WebTestClient
import org.springframework.test.web.reactive.server.expectBody
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.util.Optional

/** `PUT /api/admin/events/{id}/timetable`: hand-entered set times, rolled past midnight and pinned. */
class EventTimetableTest : BaseControllerTest() {
    @Test
    fun `PUT sets the times of two floors across midnight, clears an act left out, and pins the lineup`() {
        val (event, acts) = createNight("test:timetable-night", "Opener", "Closer", "Lower Floor", "Untimed")
        val (opener, closer, lower) = acts
        val untimed = acts[3]
        put(event.id, """{"slots":[{"artistId":$untimed,"start":"22:00"}]}""").expectStatus().isOk

        put(
            event.id,
            """
            {"slots":[
              {"artistId":$opener,"start":"23:00","end":"02:00"},
              {"artistId":$closer,"start":"07:00"},
              {"artistId":$lower,"start":"23:00","end":"08:00"}
            ]}
            """.trimIndent()
        ).expectStatus().isOk

        val stored = webTestClient.getAdminEvent(event.id)
        val times = stored.artists.associate { it.artistId to (it.setStart to it.setEnd) }
        times[opener] shouldBe (Instant.parse("2026-11-07T22:00:00Z") to Instant.parse("2026-11-08T01:00:00Z"))
        times[closer] shouldBe (Instant.parse("2026-11-08T06:00:00Z") to null)
        times[lower] shouldBe (Instant.parse("2026-11-07T22:00:00Z") to Instant.parse("2026-11-08T07:00:00Z"))
        times[untimed] shouldBe (null to null)
        stored.pinnedFields shouldBe listOf("lineup")
    }

    @Test
    fun `PUT that changes no time pins nothing`() {
        val (event, _) = createNight("test:timetable-unchanged", "Only Act")

        put(event.id, """{"slots":[]}""").expectStatus().isOk

        webTestClient.getAdminEvent(event.id).pinnedFields shouldBe emptyList()
    }

    @Test
    fun `PUT refuses an act off the lineup, an act twice and a slot without a start`() {
        val (event, acts) = createNight("test:timetable-refused", "Billed")
        val stranger = createArtist("Not Billed").id

        put(event.id, """{"slots":[{"artistId":$stranger,"start":"23:00"}]}""").expectStatus().isBadRequest
        put(event.id, """{"slots":[{"artistId":${acts[0]},"start":"23:00"},{"artistId":${acts[0]},"start":"01:00"}]}""")
            .expectStatus()
            .isBadRequest
        put(event.id, """{"slots":[{"artistId":${acts[0]}}]}""").expectStatus().isBadRequest

        webTestClient.getAdminEvent(event.id).also {
            it.pinnedFields shouldBe emptyList()
            it.artists.single().setStart shouldBe null
        }
    }

    @Test
    fun `PUT puts a set with a day on that later night of a weekender`() {
        val (event, acts) = createNight("test:timetable-weekender", "Sunday Night", "Saturday Night", endDate = LocalDate.of(2026, 11, 9))
        val (sunday, saturday) = acts

        put(
            event.id,
            """
            {"slots":[
              {"artistId":$sunday,"day":1,"start":"01:00","end":"04:00"},
              {"artistId":$saturday,"day":0,"start":"01:00","end":"04:00"}
            ]}
            """.trimIndent()
        ).expectStatus().isOk

        val times = webTestClient.getAdminEvent(event.id).artists.associate { it.artistId to (it.setStart to it.setEnd) }
        times[sunday] shouldBe (Instant.parse("2026-11-09T00:00:00Z") to Instant.parse("2026-11-09T03:00:00Z"))
        times[saturday] shouldBe (Instant.parse("2026-11-08T00:00:00Z") to Instant.parse("2026-11-08T03:00:00Z"))
    }

    @Test
    fun `PUT refuses a day after the end date, after the third night without one, and below 0`() {
        val (weekender, inWeekender) = createNight("test:timetable-day-dated", "Late", endDate = LocalDate.of(2026, 11, 8))
        val (undated, inUndated) = createNight("test:timetable-day-undated", "Later")

        put(weekender.id, """{"slots":[{"artistId":${inWeekender[0]},"day":1,"start":"23:00"}]}""").expectStatus().isOk
        put(weekender.id, """{"slots":[{"artistId":${inWeekender[0]},"day":2,"start":"01:00"}]}""").expectStatus().isBadRequest
        put(undated.id, """{"slots":[{"artistId":${inUndated[0]},"day":2,"start":"01:00"}]}""").expectStatus().isOk
        put(undated.id, """{"slots":[{"artistId":${inUndated[0]},"day":3,"start":"02:00"}]}""").expectStatus().isBadRequest
        put(undated.id, """{"slots":[{"artistId":${inUndated[0]},"day":-1,"start":"02:00"}]}""").expectStatus().isBadRequest

        webTestClient
            .getAdminEvent(undated.id)
            .artists
            .single()
            .setStart shouldBe Instant.parse("2026-11-10T00:00:00Z")
    }

    @Test
    fun `PUT for an unknown event is a 404`() {
        put(999_999, """{"slots":[]}""").expectStatus().isNotFound
    }

    /** A Saturday night in November (CET, UTC+1) that starts at 23:00, billing [names] in order, and ends on [endDate]. */
    private fun createNight(
        sourceId: String,
        vararg names: String,
        endDate: LocalDate? = null
    ): Pair<EventResponse, List<Long>> {
        val venue = createVenue(sourceId)
        val acts = names.map { createArtist("$it $sourceId").id }
        val event =
            webTestClient
                .post()
                .uri("/api/admin/events")
                .bodyValue(
                    EventRequestFixtures
                        .create(
                            venueId = venue.id,
                            sourceId = sourceId,
                            eventType = EventType.PARTY,
                            eventDate = LocalDate.of(2026, 11, 7),
                            startTime = LocalTime.of(23, 0),
                            artists = acts.mapIndexed { i, id -> EventArtistRequest(artistId = id, role = ArtistRole.DJ, billingOrder = i) }
                        ).copy(endDate = endDate?.let { Optional.of(it) })
                ).exchange()
                .expectStatus()
                .isCreated
                .expectBody<EventResponse>()
                .returnResult()
                .responseBody!!
        return event to acts
    }

    private fun put(
        id: Long,
        body: String
    ): WebTestClient.ResponseSpec =
        webTestClient
            .put()
            .uri("/api/admin/events/$id/timetable")
            .bodyValue(body)
            .header("Content-Type", "application/json")
            .exchange()
}
