package de.norm.events.promoter

import de.norm.events.BaseControllerTest
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.Test
import org.springframework.test.web.reactive.server.WebTestClient
import org.springframework.test.web.reactive.server.expectBody
import java.time.Instant

/** `PATCH /api/admin/promoters/{id}` (#7765): one field changes, the rest, the kind and the review stamp stay as stored. */
class PromoterPatchTest : BaseControllerTest() {
    private val instagram = "https://www.instagram.com/36concerts/"

    @Test
    fun `PATCH changes one field and keeps the rest, the kind and the review stamp`() {
        val created = createPromoter()

        val after = read(patch(created.id, """{"instagramUrl":"$instagram"}""").expectStatus().isOk)

        after.instagramUrl shouldBe instagram
        after.copy(instagramUrl = null, updatedAt = null) shouldBe created.copy(updatedAt = null)
        after.kind shouldBe "collective"
        after.reviewedAt shouldBe REVIEWED
    }

    @Test
    fun `PATCH clears a field with null, and sets and clears the kind`() {
        val created = createPromoter()

        patch(created.id, """{"websiteUrl":null}""").expectStatus().isOk
        get(created.id).websiteUrl shouldBe null

        patch(created.id, """{"kind":"label"}""").expectStatus().isOk
        get(created.id).kind shouldBe "label"
        patch(created.id, """{"kind":null}""").expectStatus().isOk
        get(created.id).also {
            it.kind shouldBe null
            it.slug shouldBe created.slug
            it.description shouldBe created.description
        }
    }

    @Test
    fun `a dry run answers as the write does and stores nothing`() {
        val created = createPromoter()

        val dryRun = read(patch(created.id, """{"instagramUrl":"$instagram"}""", dryRun = true).expectStatus().isOk)

        dryRun.instagramUrl shouldBe instagram
        get(created.id) shouldBe created
    }

    @Test
    fun `expect writes on a match, a null included, and refuses a stale value with a 409`() {
        val created = createPromoter()

        patch(created.id, """{"instagramUrl":"$instagram","expect":{"instagramUrl":"https://www.instagram.com/x/"}}""")
            .expectStatus()
            .isEqualTo(409)
        get(created.id).instagramUrl shouldBe null

        patch(created.id, """{"kind":"label","expect":{"kind":"promoter"}}""").expectStatus().isEqualTo(409)
        patch(created.id, """{"instagramUrl":"$instagram","expect":{"instagramUrl":null,"kind":"collective"}}""")
            .expectStatus()
            .isOk
        get(created.id).instagramUrl shouldBe instagram
    }

    @Test
    fun `PATCH refuses a name, an unknown field and a website in the Instagram field, and answers 404 for an unknown promoter`() {
        val created = createPromoter()

        patch(created.id, """{"name":"Renamed"}""")
            .expectStatus()
            .isBadRequest
            .expectBody<String>()
            .returnResult()
            .responseBody!! shouldContain "name"
        patch(created.id, """{"slug":"x"}""").expectStatus().isBadRequest
        patch(created.id, """{"instagramUrl":"https://36concerts.de"}""").expectStatus().isBadRequest
        patch(99_999, """{"websiteUrl":null}""").expectStatus().isNotFound
        get(created.id) shouldBe created
    }

    /** Read back after the POST: the POST answers its clock's nanoseconds, the stored row only microseconds. */
    private fun createPromoter(): PromoterResponse =
        get(
            read(
                webTestClient
                    .post()
                    .uri("/api/admin/promoters")
                    .bodyValue(PromoterRequestFixtures.concerts36().copy(kind = PromoterKind.fromSlug("collective"), reviewedAt = REVIEWED))
                    .exchange()
                    .expectStatus()
                    .isCreated
            ).id
        )

    private fun patch(
        id: Long,
        body: String,
        dryRun: Boolean = false
    ): WebTestClient.ResponseSpec =
        webTestClient
            .patch()
            .uri("/api/admin/promoters/$id" + if (dryRun) "?dryRun=true" else "")
            .header("Content-Type", "application/json")
            .bodyValue(body)
            .exchange()

    private fun get(id: Long): PromoterResponse =
        read(
            webTestClient
                .get()
                .uri("/api/admin/promoters/$id")
                .exchange()
                .expectStatus()
                .isOk
        )

    private fun read(spec: WebTestClient.ResponseSpec): PromoterResponse = spec.expectBody<PromoterResponse>().returnResult().responseBody!!

    private companion object {
        val REVIEWED: Instant = Instant.parse("2026-12-01T12:00:00Z")
    }
}
