package de.norm.events

import de.norm.events.event.EventRequestFixtures
import de.norm.events.event.EventResponse
import org.junit.jupiter.api.Test
import org.springframework.http.HttpMethod
import org.springframework.test.web.reactive.server.WebTestClient
import org.springframework.test.web.reactive.server.expectBody

/** The 400 for a body Jackson cannot read names the field and the reason (#814, #7509). */
class InvalidInputMessageTest : BaseControllerTest() {
    @Test
    fun `a null for a field that cannot be null names the field`() {
        val venue = createVenue("Null Venue")

        send("POST", "/api/admin/events", """{"venueId":${venue.id},"title":"T","eventDate":"2027-01-09","sourceId":"test:null","priceCurrency":null}""")
            .expectDetail("Field 'priceCurrency' must not be null.")
    }

    @Test
    fun `a missing field that cannot be null names the field`() {
        send("POST", "/api/admin/venues", """{"city":"Berlin"}""").expectDetail("Field 'name' must not be null.")
    }

    @Test
    fun `a missing number field that cannot be null names the field`() {
        send("POST", "/api/admin/events", """{"title":"T"}""").expectDetail("Field 'venueId' must not be null.")
    }

    @Test
    fun `a null for a number field that cannot be null names the field`() {
        send("POST", "/api/admin/events", """{"venueId":null,"title":"T"}""").expectDetail("Field 'venueId' must not be null.")
    }

    @Test
    fun `an array where a number belongs is not called null`() {
        send("POST", "/api/admin/events", """{"venueId":[1],"title":"T"}""")
            .expectStatus()
            .isBadRequest
            .expectBody()
            .jsonPath("$.detail")
            .value<String> { check(!it.contains("must not be null")) { it } }
    }

    @Test
    fun `a value that does not parse names the field, the value and the type`() {
        val event = createEvent("test:bad-date")

        send("PATCH", "/api/admin/events/${event.id}", """{"eventDate":"2027-13-01"}""")
            .expectDetail("Field 'eventDate': '2027-13-01' is not a valid LocalDate.")
    }

    @Test
    fun `a nested value that does not parse names its path`() {
        val event = createEvent("test:bad-role")

        send("PATCH", "/api/admin/events/${event.id}", """{"artists":[{"artistId":1,"role":"NOPE"}]}""")
            .expectDetail("Field 'artists[0].role': 'NOPE' is not a valid ArtistRole.")
    }

    @Test
    fun `an unknown field names the field and what the endpoint accepts`() {
        val event = createEvent("test:unknown")

        send("PATCH", "/api/admin/events/${event.id}", """{"setStart":"20:00"}""")
            .expectStatus()
            .isBadRequest
            .expectBody()
            .jsonPath("$.detail")
            .value<String> { check(it.startsWith("Unknown field 'setStart'. Accepted: ")) { it } }
    }

    private fun send(
        method: String,
        uri: String,
        body: String
    ): WebTestClient.ResponseSpec =
        webTestClient
            .method(HttpMethod.valueOf(method))
            .uri(uri)
            .header("Content-Type", "application/json")
            .bodyValue(body)
            .exchange()

    private fun WebTestClient.ResponseSpec.expectDetail(detail: String) {
        expectStatus()
            .isBadRequest
            .expectBody()
            .jsonPath("$.detail")
            .isEqualTo(detail)
    }

    private fun createEvent(sourceId: String): EventResponse {
        val venue = createVenue(sourceId)
        return webTestClient
            .post()
            .uri("/api/admin/events")
            .bodyValue(EventRequestFixtures.create(venueId = venue.id, sourceId = sourceId))
            .exchange()
            .expectStatus()
            .isCreated
            .expectBody<EventResponse>()
            .returnResult()
            .responseBody!!
    }
}
