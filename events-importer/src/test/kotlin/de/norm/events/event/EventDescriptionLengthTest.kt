package de.norm.events.event

import de.norm.events.BaseControllerTest
import de.norm.events.artist.ArtistRequestFixtures
import de.norm.events.artist.ArtistResponse
import de.norm.events.venue.VenueRequestFixtures
import de.norm.events.venue.VenueResponse
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.springframework.r2dbc.core.await
import org.springframework.test.web.reactive.server.WebTestClient
import org.springframework.test.web.reactive.server.expectBody

/** The description limit binds a hand edit only where it changes the text: an import stores longer ones (#6057). */
class EventDescriptionLengthTest : BaseControllerTest() {
    private val imported = "x".repeat(14_000)
    private val tooLong = "y".repeat(DESCRIPTION_MAX_LENGTH + 1)

    @Test
    fun `PATCH with only artists on an event with a long stored description pins the lineup`() {
        val created = createEvent("test:long-patch-artists", stored = imported)
        val artist = createArtist("Long Description Act")

        patch(created.id, """{"artists":[{"artistId":${artist.id}}]}""").expectStatus().isOk

        getEvent(created.id).also {
            it.artists.map { billed -> billed.artistId } shouldBe listOf(artist.id)
            it.pinnedFields shouldBe listOf("lineup")
            it.description shouldBe imported
        }
    }

    @Test
    fun `PUT with the long stored description unchanged saves the other fields and pins no description`() {
        val created = createEvent("test:long-put-unchanged", stored = imported)

        put(created.id, request(created).copy(description = imported, eventType = EventType.OTHER)).expectStatus().isOk

        getEvent(created.id).also {
            it.eventType shouldBe EventType.OTHER
            it.pinnedFields shouldBe listOf("eventType")
            it.description shouldBe imported
        }
    }

    @Test
    fun `PUT and PATCH refuse a new description over the limit, also on a long stored one`() {
        val short = createEvent("test:long-new-on-short", stored = "A short text.")
        val long = createEvent("test:long-new-on-long", stored = imported)
        val none = createEvent("test:long-new-on-null", stored = null)

        listOf(short, long, none).forEach { event ->
            put(event.id, request(event).copy(description = tooLong))
                .expectStatus()
                .isBadRequest
                .expectBody()
                .jsonPath("$.detail")
                .isEqualTo("description: Description must not exceed 10000 characters")
            patch(event.id, """{"description":"$tooLong"}""").expectStatus().isBadRequest
            // One character less than the stored text is a new text, and it is still over the limit.
            patch(event.id, """{"description":"${imported.dropLast(1)}"}""").expectStatus().isBadRequest
        }
        getEvent(long.id).also {
            it.description shouldBe imported
            it.pinnedFields shouldBe emptyList()
        }
    }

    @Test
    fun `a long stored description changes to a shorter one, to the limit, and to none`() {
        val created = createEvent("test:long-to-short", stored = imported)
        val atLimit = "z".repeat(DESCRIPTION_MAX_LENGTH)

        patch(created.id, """{"description":"A short text."}""").expectStatus().isOk
        getEvent(created.id).also {
            it.description shouldBe "A short text."
            it.pinnedFields shouldBe listOf("description")
        }

        put(created.id, request(created).copy(description = atLimit)).expectStatus().isOk
        getEvent(created.id).description shouldBe atLimit

        patch(created.id, """{"description":null}""").expectStatus().isOk
        getEvent(created.id).description shouldBe null
    }

    @Test
    fun `an event with no stored description takes an edit of another field and a first description`() {
        val created = createEvent("test:long-null-stored", stored = null)

        patch(created.id, """{"eventType":"OTHER"}""").expectStatus().isOk
        put(created.id, request(created).copy(description = "A first text.")).expectStatus().isOk

        getEvent(created.id).description shouldBe "A first text."
    }

    @Test
    fun `POST refuses a description over the limit and takes one at the limit`() {
        val venue = createVenue("test:long-post")
        val body = EventRequestFixtures.create(venueId = venue.id, sourceId = "test:long-post")

        post(body.copy(description = tooLong)).expectStatus().isBadRequest
        post(body.copy(description = "z".repeat(DESCRIPTION_MAX_LENGTH))).expectStatus().isCreated
    }

    /** The PUT body that changes nothing of [event] but the description, which the caller sets. */
    private fun request(event: EventResponse): EventRequest = EventRequestFixtures.create(venueId = event.venueId, sourceId = event.sourceId)

    /** An event whose description is [stored], written past the API as an import writes it. */
    private fun createEvent(
        sourceId: String,
        stored: String?
    ): EventResponse {
        val venue = createVenue(sourceId)
        val created =
            post(EventRequestFixtures.create(venueId = venue.id, sourceId = sourceId))
                .expectStatus()
                .isCreated
                .expectBody<EventResponse>()
                .returnResult()
                .responseBody!!
        if (stored != null) {
            runBlocking {
                databaseClient
                    .sql("UPDATE events.event SET description = :text WHERE id = :id")
                    .bind("text", stored)
                    .bind("id", created.id)
                    .await()
            }
        }
        return getEvent(created.id).also { it.description shouldBe stored }
    }

    private fun createVenue(name: String): VenueResponse =
        webTestClient
            .post()
            .uri("/api/admin/venues")
            .bodyValue(VenueRequestFixtures.create(name = name))
            .exchange()
            .expectStatus()
            .isCreated
            .expectBody<VenueResponse>()
            .returnResult()
            .responseBody!!

    private fun createArtist(name: String): ArtistResponse =
        webTestClient
            .post()
            .uri("/api/admin/artists")
            .bodyValue(ArtistRequestFixtures.create(name = name))
            .exchange()
            .expectStatus()
            .isCreated
            .expectBody<ArtistResponse>()
            .returnResult()
            .responseBody!!

    private fun post(body: EventRequest): WebTestClient.ResponseSpec =
        webTestClient
            .post()
            .uri("/api/admin/events")
            .bodyValue(body)
            .exchange()

    private fun put(
        id: Long,
        body: EventRequest
    ): WebTestClient.ResponseSpec =
        webTestClient
            .put()
            .uri("/api/admin/events/$id")
            .bodyValue(body)
            .exchange()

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

    private fun getEvent(id: Long): EventResponse =
        webTestClient
            .get()
            .uri("/api/admin/events/$id")
            .exchange()
            .expectStatus()
            .isOk
            .expectBody<EventResponse>()
            .returnResult()
            .responseBody!!
}
