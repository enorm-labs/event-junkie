package de.norm.events.common

import de.norm.events.BaseControllerTest
import de.norm.events.event.EventRequestFixtures
import de.norm.events.event.EventResponse
import org.junit.jupiter.api.Test
import org.springframework.test.web.reactive.server.WebTestClient
import org.springframework.test.web.reactive.server.expectBody
import java.math.BigDecimal

/** A PATCH's `expect` (#7508): a match writes, a stale value is a 409 that writes nothing, an unknown key a 400. */
class PatchExpectTest : BaseControllerTest() {
    @Test
    fun `an event PATCH writes when expect matches and refuses a stale value`() {
        val event = createEvent("test:expect-event", genre = "Techno")
        val uri = "/api/admin/events/${event.id}"

        patch(uri, """{"genre":"House","expect":{"genre":"Techno, House"}}""")
            .expectStatus()
            .isEqualTo(409)
            .expectBody()
            .jsonPath("$.detail")
            .isEqualTo("Field 'genre' is \"Techno\" now, not the expected \"Techno, House\". Read the row again.")
        read(uri, "genre", "Techno")

        patch(uri, """{"genre":"House","expect":{"genre":"Techno"}}""").expectStatus().isOk
        read(uri, "genre", "House")
    }

    @Test
    fun `a venue PATCH writes when expect matches and refuses a stale value`() {
        val venue = createVenue("Expect Venue")
        val uri = "/api/admin/venues/${venue.id}"

        patch(uri, """{"city":"Potsdam","expect":{"city":"Hamburg"}}""").expectStatus().isEqualTo(409)
        read(uri, "city", venue.city)

        patch(uri, """{"city":"Potsdam","expect":{"city":"${venue.city}"}}""").expectStatus().isOk
        read(uri, "city", "Potsdam")
    }

    @Test
    fun `an artist PATCH writes when expect matches, a null included, and refuses a stale value`() {
        val artist = createArtist("Expect Artist")
        val uri = "/api/admin/artists/${artist.id}"
        val url = "https://open.spotify.com/artist/0123456789abcdefghijkl"

        patch(uri, """{"spotifyUrl":"$url","expect":{"spotifyUrl":"https://example.de"}}""").expectStatus().isEqualTo(409)
        read(uri, "spotifyUrl", null)

        patch(uri, """{"spotifyUrl":"$url","expect":{"spotifyUrl":null}}""").expectStatus().isOk
        read(uri, "spotifyUrl", url)
    }

    @Test
    fun `a price in expect compares by value`() {
        val event = createEvent("test:expect-price", pricePresale = BigDecimal("12.50"))

        patch("/api/admin/events/${event.id}", """{"priceNote":"AK","expect":{"pricePresale":12.5}}""").expectStatus().isOk
    }

    @Test
    fun `an unknown field in expect is a 400`() {
        val event = createEvent("test:expect-unknown")

        patch("/api/admin/events/${event.id}", """{"genre":"House","expect":{"genree":"Techno"}}""")
            .expectStatus()
            .isBadRequest
            .expectBody()
            .jsonPath("$.detail")
            .value<String> { check(it.startsWith("Unknown field 'genree' in expect. Accepted: ")) { it } }
    }

    private fun patch(
        uri: String,
        body: String
    ): WebTestClient.ResponseSpec =
        webTestClient
            .patch()
            .uri(uri)
            .header("Content-Type", "application/json")
            .bodyValue(body)
            .exchange()

    private fun read(
        uri: String,
        field: String,
        expected: String?
    ) {
        val path =
            webTestClient
                .get()
                .uri(uri)
                .exchange()
                .expectStatus()
                .isOk
                .expectBody()
                .jsonPath("$.$field")
        if (expected == null) path.isEmpty() else path.isEqualTo(expected)
    }

    private fun createEvent(
        sourceId: String,
        genre: String? = null,
        pricePresale: BigDecimal? = null
    ): EventResponse {
        val venue = createVenue(sourceId)
        return webTestClient
            .post()
            .uri("/api/admin/events")
            .bodyValue(EventRequestFixtures.create(venueId = venue.id, sourceId = sourceId, genre = genre, pricePresale = pricePresale))
            .exchange()
            .expectStatus()
            .isCreated
            .expectBody<EventResponse>()
            .returnResult()
            .responseBody!!
    }
}
