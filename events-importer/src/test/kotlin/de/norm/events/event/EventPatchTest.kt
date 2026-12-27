package de.norm.events.event

import de.norm.events.BaseControllerTest
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.springframework.test.web.reactive.server.WebTestClient
import org.springframework.test.web.reactive.server.expectBody
import java.math.BigDecimal

/** `PATCH /api/admin/events/{id}` (#3995): one field changes and pins, the rest stays as stored. */
class EventPatchTest : BaseControllerTest() {
    @Test
    fun `PATCH changes one field, pins only it, and keeps the rest`() {
        val created = createEvent("test:patch-one")

        patch(created.id, """{"eventType":"OTHER"}""").expectStatus().isOk

        webTestClient.getAdminEvent(created.id).also {
            it.eventType shouldBe EventType.OTHER
            it.pinnedFields shouldBe listOf("eventType")
            it.title shouldBe created.title
            it.pricePresale shouldBe created.pricePresale
            it.promoterIds shouldBe created.promoterIds
            it.slug shouldBe created.slug
        }
    }

    @Test
    fun `PATCH with an explicit null clears a clearable field`() {
        val created = createEvent("test:patch-clear")
        created.pricePresale shouldBe BigDecimal("38.00")

        patch(created.id, """{"pricePresale":null}""").expectStatus().isOk

        webTestClient.getAdminEvent(created.id).also {
            it.pricePresale shouldBe null
            it.pinnedFields shouldBe listOf("pricePresale")
        }
    }

    @Test
    fun `PATCH names a move in one call`() {
        val created = createEvent("test:patch-move")

        patch(created.id, """{"status":"RELOCATED","relocatedTo":"Huxleys"}""").expectStatus().isOk

        webTestClient.getAdminEvent(created.id).also {
            it.status shouldBe EventStatus.RELOCATED
            it.relocatedTo shouldBe "Huxleys"
            it.pinnedFields shouldBe listOf("status")
        }
    }

    @Test
    fun `PATCH sets the spoken languages in the stored order, and an empty list clears them`() {
        val created = createEvent("test:patch-languages")

        patch(created.id, """{"spokenLanguages":["ru","de"]}""").expectStatus().isOk
        webTestClient.getAdminEvent(created.id).also {
            it.spokenLanguages shouldBe listOf("de", "ru")
            it.pinnedFields shouldBe listOf("spokenLanguages")
        }

        patch(created.id, """{"spokenLanguages":[]}""").expectStatus().isOk
        webTestClient.getAdminEvent(created.id).spokenLanguages shouldBe emptyList()
    }

    @Test
    fun `PATCH sets the extra types without the primary, and an empty list clears them`() {
        val created = createEvent("test:patch-extra-types")

        created.eventType shouldBe EventType.CONCERT

        patch(created.id, """{"extraEventTypes":["COMEDY","CONCERT"]}""").expectStatus().isOk
        webTestClient.getAdminEvent(created.id).also {
            it.extraEventTypes shouldBe listOf(EventType.COMEDY)
            it.pinnedFields shouldBe listOf("extraEventTypes")
        }

        patch(created.id, """{"extraEventTypes":[]}""").expectStatus().isOk
        webTestClient.getAdminEvent(created.id).extraEventTypes shouldBe emptyList()
        patch(created.id, """{"extraEventTypes":["NOT_A_TYPE"]}""").expectStatus().isBadRequest
    }

    @Test
    fun `PATCH sets an end date, pins the date, refuses one before the start, and clears it with null`() {
        val created = createEvent("test:patch-end-date")
        val end = created.eventDate.plusDays(2)

        patch(created.id, """{"endDate":"$end"}""").expectStatus().isOk
        webTestClient.getAdminEvent(created.id).also {
            it.endDate shouldBe end
            it.eventDate shouldBe created.eventDate
            it.pinnedFields shouldBe listOf("eventDate")
        }

        patch(created.id, """{"endDate":"${created.eventDate.minusDays(1)}"}""").expectStatus().isBadRequest
        webTestClient.getAdminEvent(created.id).endDate shouldBe end

        patch(created.id, """{"endDate":null}""").expectStatus().isOk
        webTestClient.getAdminEvent(created.id).endDate shouldBe null
    }

    @Test
    fun `PATCH refuses the identity key, an unknown field and a blank title`() {
        val created = createEvent("test:patch-refused")

        patch(created.id, """{"sourceId":"manual:other"}""").expectStatus().isBadRequest
        patch(created.id, """{"setStart":"2026-06-12T20:00:00Z"}""").expectStatus().isBadRequest
        patch(created.id, """{"title":""}""").expectStatus().isBadRequest
        patch(created.id, """{"spokenLanguages":["xx"]}""").expectStatus().isBadRequest
        webTestClient.getAdminEvent(created.id).pinnedFields shouldBe emptyList()
    }

    @Test
    fun `PATCH of an unknown event is a 404`() {
        patch(999_999, """{"eventType":"OTHER"}""").expectStatus().isNotFound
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

    private fun createEvent(sourceId: String): EventResponse {
        val venue = createVenue(sourceId)
        return webTestClient
            .post()
            .uri("/api/admin/events")
            .bodyValue(EventRequestFixtures.create(venueId = venue.id, sourceId = sourceId, pricePresale = BigDecimal("38.00")))
            .exchange()
            .expectStatus()
            .isCreated
            .expectBody<EventResponse>()
            .returnResult()
            .responseBody!!
    }
}
