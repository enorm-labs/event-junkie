package de.norm.events.venue

import de.norm.events.BaseControllerTest
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.Test
import org.springframework.test.web.reactive.server.WebTestClient
import org.springframework.test.web.reactive.server.expectBody
import java.time.Instant

/** `PATCH /api/admin/venues/{id}` (#7507): one field changes, the rest stays as stored. */
class VenuePatchTest : BaseControllerTest() {
    @Test
    fun `PATCH changes one field and keeps the rest, the image and the descriptions included`() {
        val created =
            createVenue(
                VenueRequestFixtures.astra(imageUrl = "https://example.com/astra.jpg").copy(
                    imageAttribution = "Photographer, via Wikimedia Commons",
                    imageLicenceId = "CC-BY-SA-4.0",
                    imageSourceUrl = "https://commons.wikimedia.org/wiki/File:Astra.jpg",
                    descriptionAlt = "Eine große Konzerthalle auf dem RAW-Gelände.",
                    descriptionAltLanguage = "de"
                )
            )
        // Read back, because the create answer carries the JVM clock's nanoseconds and the database keeps microseconds.
        val before = getVenue(created.id)
        val reviewed = Instant.parse("2026-12-27T12:00:00Z")

        val after = patch(created.id, """{"reviewedAt":"$reviewed"}""").expectBody<VenueResponse>().returnResult().responseBody!!

        after.reviewedAt shouldBe reviewed
        after.copy(reviewedAt = null, updatedAt = null) shouldBe before.copy(updatedAt = null)
    }

    @Test
    fun `PATCH clears a field with null, replaces the types, and a new name moves the slug`() {
        val created = createVenue()

        patch(created.id, """{"websiteUrl":null,"venueTypes":["club"],"name":"Astra Berlin"}""").expectStatus().isOk

        getVenue(created.id).also {
            it.websiteUrl shouldBe null
            it.venueTypes shouldBe listOf("club")
            it.name shouldBe "Astra Berlin"
            it.slug shouldBe "astra-berlin"
            it.district shouldBe created.district
            it.capacity shouldBe created.capacity
        }
    }

    @Test
    fun `PATCH refuses an unknown field, a blank name and a district that is not one, and answers 404 for an unknown venue`() {
        val created = createVenue()

        patch(created.id, """{"slug":"x"}""").expectStatus().isBadRequest
        patch(created.id, """{"name":""}""").expectStatus().isBadRequest
        patch(created.id, """{"district":"mitte-ost"}""").expectStatus().isBadRequest
        patch(99_999, """{"capacity":10}""").expectStatus().isNotFound
    }

    @Test
    fun `PATCH refuses a size class the capacity contradicts, and takes one with the capacity cleared`() {
        val created = createVenue()

        patch(created.id, """{"sizeClass":"small"}""")
            .expectStatus()
            .isBadRequest
            .expectBody<String>()
            .returnResult()
            .responseBody
            .shouldContain("a capacity of 1500 is 'large'")
        patch(created.id, """{"sizeClass":"large"}""").expectStatus().isOk
        getVenue(created.id).sizeClass shouldBe "large"

        patch(created.id, """{"capacity":null,"sizeClass":"small"}""").expectStatus().isOk
        getVenue(created.id).also {
            it.capacity shouldBe null
            it.sizeClass shouldBe "small"
        }
        patch(created.id, """{"sizeClass":"tiny"}""").expectStatus().isBadRequest
    }

    private fun getVenue(id: Long): VenueResponse =
        webTestClient
            .get()
            .uri("/api/admin/venues/$id")
            .exchange()
            .expectStatus()
            .isOk
            .expectBody<VenueResponse>()
            .returnResult()
            .responseBody!!

    private fun patch(
        id: Long,
        body: String
    ): WebTestClient.ResponseSpec =
        webTestClient
            .patch()
            .uri("/api/admin/venues/$id")
            .header("Content-Type", "application/json")
            .bodyValue(body)
            .exchange()
}
