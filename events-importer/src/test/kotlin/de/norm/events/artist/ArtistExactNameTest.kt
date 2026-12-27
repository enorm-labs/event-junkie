package de.norm.events.artist

import de.norm.events.BaseControllerTest
import de.norm.events.common.PageResponse
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.web.reactive.server.expectBody

/** `GET /api/admin/artists?exactName=` (#7510): the rows of exactly that name, letter case included. */
class ArtistExactNameTest : BaseControllerTest() {
    @Autowired
    private lateinit var artistRepository: ArtistRepository

    @Test
    fun `exactName finds the name itself, not a longer one and not another letter case`() {
        val adicts = createArtist("The Adicts")
        createArtist("The Adicts Live")

        find("The Adicts").map { it.id } shouldBe listOf(adicts.id)
        find("the adicts") shouldBe emptyList()
        find("Adicts") shouldBe emptyList()
    }

    @Test
    fun `exactName returns every row of one name`() {
        val first = createArtist("Amo")
        // The API refuses a second row of one slug, so the homonym goes in as the import stores one: its own slug.
        val second = runBlocking { artistRepository.save(ArtistEntity(name = "Amo", slug = "amo-2")) }

        find("Amo").map { it.id } shouldContainExactlyInAnyOrder listOf(first.id, second.id)
    }

    @Test
    fun `exactName matches a decomposed accent against the stored composed one`() {
        val created = createArtist("Café Tacvba")

        find("Cafe\u0301 Tacvba").map { it.id } shouldBe listOf(created.id)
    }

    @Test
    fun `exactName together with name is a 400`() {
        webTestClient
            .get()
            .uri("/api/admin/artists?name=amo&exactName=Amo")
            .exchange()
            .expectStatus()
            .isBadRequest
    }

    private fun find(exactName: String): List<ArtistResponse> =
        webTestClient
            .get()
            .uri { it.path("/api/admin/artists").queryParam("exactName", "{name}").build(exactName) }
            .exchange()
            .expectStatus()
            .isOk
            .expectBody<PageResponse<ArtistResponse>>()
            .returnResult()
            .responseBody!!
            .content
}
