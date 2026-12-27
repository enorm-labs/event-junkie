package de.norm.events.artist

import de.norm.events.BaseControllerTest
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.springframework.test.web.reactive.server.WebTestClient
import org.springframework.test.web.reactive.server.expectBody

/** `PATCH /api/admin/artists/{id}` (#7507): one field changes, the rest and the MusicBrainz verdict stay as stored. */
class ArtistPatchTest : BaseControllerTest() {
    @Test
    fun `PATCH changes one field, keeps the rest and the MusicBrainz verdict, and never sends the stored id back`() {
        val created =
            createArtist(
                ArtistRequestFixtures
                    .adicts(imageUrl = "https://example.com/adicts.jpg")
                    .copy(
                        imageAttribution = "Photographer, via Wikimedia Commons",
                        imageLicenceId = "CC-BY-SA-4.0",
                        imageSourceUrl = "https://commons.wikimedia.org/wiki/File:Adicts.jpg"
                    )
            )
        val before = putMusicBrainzId(created.id)

        val after = patch(created.id, """{"bandcampUrl":"https://theadicts.bandcamp.com/"}""").expectBody<ArtistResponse>().returnResult().responseBody!!

        after.bandcampUrl shouldBe "https://theadicts.bandcamp.com/"
        after.copy(bandcampUrl = null, updatedAt = null) shouldBe before.copy(updatedAt = null)
        after.musicbrainzMatch shouldBe MusicBrainzMatch.EXACT
        after.namePinned shouldBe false
        ArtistPatchRequest().mergedOnto(after).musicbrainzId shouldBe null
    }

    @Test
    fun `PATCH clears a field with null, and a changed name pins it and moves the slug`() {
        val created = createArtist()

        patch(created.id, """{"websiteUrl":null}""").expectStatus().isOk
        getArtist(created.id).websiteUrl shouldBe null

        patch(created.id, """{"name":"The Adicts UK"}""").expectStatus().isOk
        getArtist(created.id).also {
            it.name shouldBe "The Adicts UK"
            it.slug shouldBe "the-adicts-uk"
            it.namePinned shouldBe true
            it.description shouldBe created.description
        }
    }

    @Test
    fun `PATCH refuses an unknown field and a blank name, and answers 404 for an unknown artist`() {
        val created = createArtist()

        patch(created.id, """{"slug":"x"}""").expectStatus().isBadRequest
        patch(created.id, """{"name":""}""").expectStatus().isBadRequest
        patch(99_999, """{"websiteUrl":null}""").expectStatus().isNotFound
        getArtist(created.id).name shouldBe created.name
    }

    private fun patch(
        id: Long,
        body: String
    ): WebTestClient.ResponseSpec =
        webTestClient
            .patch()
            .uri("/api/admin/artists/$id")
            .header("Content-Type", "application/json")
            .bodyValue(body)
            .exchange()

    private fun getArtist(id: Long): ArtistResponse =
        webTestClient
            .get()
            .uri("/api/admin/artists/$id")
            .exchange()
            .expectStatus()
            .isOk
            .expectBody<ArtistResponse>()
            .returnResult()
            .responseBody!!

    private fun putMusicBrainzId(id: Long): ArtistResponse =
        webTestClient
            .put()
            .uri("/api/admin/artists/$id/musicbrainz-id")
            .bodyValue(MusicBrainzIdRequest(MBID))
            .exchange()
            .expectStatus()
            .isOk
            .expectBody<ArtistResponse>()
            .returnResult()
            .responseBody!!

    private companion object {
        const val MBID = "06e3bce0-c612-4a5f-b095-9ffed1e4a656"
    }
}
