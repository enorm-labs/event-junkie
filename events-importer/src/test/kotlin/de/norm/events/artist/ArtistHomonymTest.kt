package de.norm.events.artist

import de.norm.events.BaseControllerTest
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.HttpMethod
import org.springframework.test.web.reactive.server.WebTestClient
import org.springframework.test.web.reactive.server.expectBody

/** `homonym=true` on the artist writes (#8000): a second act of a stored name gets a row and a slug of its own. */
class ArtistHomonymTest : BaseControllerTest() {
    @Autowired
    private lateinit var artistRepository: ArtistRepository

    @Autowired
    private lateinit var slugAliasStore: ArtistSlugAliasStore

    @Test
    fun `POST with the flag numbers each further act of one name, and shows the plain name`() {
        createArtist("Romero").slug shouldBe "romero"

        createHomonym("Romero").also {
            it.name shouldBe "Romero"
            it.slug shouldBe "romero-2"
        }
        createHomonym("ROMERO").slug shouldBe "romero-3"
    }

    @Test
    fun `POST with the flag and a free plain slug gives the plain slug`() {
        createHomonym("Romero").slug shouldBe "romero"
    }

    @Test
    fun `POST without the flag, or with it false, is still the 409`() {
        val holder = createArtist("Romero")

        listOf("", "?homonym=false").forEach { query ->
            val detail = send(HttpMethod.POST, query, """{"name":"Romero"}""").expectStatus().isEqualTo(409).detail()
            detail shouldContain "artist ${holder.id} 'Romero'"
            detail shouldContain "homonym=true"
        }
    }

    @Test
    fun `a number that is a former slug or reserved by an override entry is skipped`() {
        createArtist("Romero")
        val renamed = createArtist("Romero 2")
        patch(renamed.id, """{"name":"Other Act"}""")
        createHomonym("Romero").slug shouldBe "romero-3"

        // `spy-2` and `spy-3` are source-scoped entries, `moe-2` is an unscoped one. None has a row here.
        createArtist("Spy")
        createHomonym("Spy").slug shouldBe "spy-4"
        createArtist("moe.")
        createHomonym("moe.").slug shouldBe "moe-3"
    }

    @Test
    fun `a plain slug that is another artist's former slug gives a number`() {
        val renamed = createArtist("Old Act")
        patch(renamed.id, """{"name":"New Act"}""")

        createHomonym("Old Act").slug shouldBe "old-act-2"
        runBlocking { slugAliasStore.artistIdOf("old-act") } shouldBe renamed.id
    }

    @Test
    fun `a name of the full length gets a number too`() {
        val name = "a".repeat(255)
        createArtist(name)

        createHomonym(name).slug shouldBe "$name-2"
    }

    @Test
    fun `PATCH with the flag renames to a taken name, keeps the old slug as an alias, and a later link edit keeps the number`() {
        createArtist("Romero")
        val dj = createArtist("Romero (BO)")

        send(HttpMethod.PATCH, "/${dj.id}", """{"name":"Romero"}""").expectStatus().isEqualTo(409)

        val renamed = patch(dj.id, """{"name":"Romero"}""", "?homonym=true")
        assertSoftly {
            renamed.name shouldBe "Romero"
            renamed.slug shouldBe "romero-2"
            renamed.namePinned shouldBe true
            runBlocking { slugAliasStore.artistIdOf("romero-bo") } shouldBe dj.id
        }

        patch(dj.id, """{"soundcloudUrl":"https://soundcloud.com/romero-dj"}""").slug shouldBe "romero-2"
        patch(dj.id, """{"name":"ROMERO"}""").slug shouldBe "romero-2"
    }

    @Test
    fun `PATCH with the flag and dryRun answers the numbered slug and stores nothing`() {
        createArtist("Romero")
        val dj = createArtist("Romero (BO)")

        val preview = patch(dj.id, """{"name":"Romero"}""", "?dryRun=true&homonym=true")

        preview.slug shouldBe "romero-2"
        runBlocking {
            artistRepository.findById(dj.id)?.let { it.name to it.slug } shouldBe ("Romero (BO)" to "romero-bo")
            artistRepository.findBySlug("romero-2") shouldBe null
            slugAliasStore.artistIdOf("romero-bo") shouldBe null
        }
    }

    @Test
    fun `a homonym row keeps its own number on a rename that folds to the same slug, and takes it back after another name`() {
        createArtist("Romero")
        val dj = createHomonym("Romero")

        patch(dj.id, """{"name":"Roméro"}""", "?homonym=true").slug shouldBe "romero-2"
        runBlocking { slugAliasStore.artistIdOf("romero-2") } shouldBe null

        patch(dj.id, """{"name":"Romero X"}""").slug shouldBe "romero-x"
        createHomonym("Romero").slug shouldBe "romero-3"

        patch(dj.id, """{"name":"Romero"}""", "?homonym=true").slug shouldBe "romero-2"
        runBlocking { slugAliasStore.artistIdOf("romero-2") } shouldBe null
    }

    @Test
    fun `a row under a reserved number takes that number back after a rename`() {
        createArtist("Maschine")
        val singer = runBlocking { artistRepository.save(ArtistEntity(name = "Maschine", slug = "maschine-2")) }
        val id = requireNotNull(singer.id)
        patch(id, """{"name":"Dieter Birr"}""")

        patch(id, """{"name":"Maschine"}""", "?homonym=true").slug shouldBe "maschine-2"
    }

    @Test
    fun `PUT takes the flag as PATCH does`() {
        createArtist("Romero")
        val dj = createArtist("Romero (BO)")

        send(HttpMethod.PUT, "/${dj.id}", """{"name":"Romero"}""").expectStatus().isEqualTo(409)
        send(HttpMethod.PUT, "/${dj.id}?homonym=true", """{"name":"Romero"}""").artist().slug shouldBe "romero-2"
    }

    private fun createHomonym(name: String): ArtistResponse = send(HttpMethod.POST, "?homonym=true", """{"name":"$name"}""").expectStatus().isCreated.artist()

    private fun patch(
        id: Long,
        body: String,
        query: String = ""
    ): ArtistResponse = send(HttpMethod.PATCH, "/$id$query", body).expectStatus().isOk.artist()

    private fun send(
        method: HttpMethod,
        path: String,
        body: String
    ): WebTestClient.ResponseSpec =
        webTestClient
            .method(method)
            .uri("/api/admin/artists$path")
            .header("Content-Type", "application/json")
            .bodyValue(body)
            .exchange()

    private fun WebTestClient.ResponseSpec.artist(): ArtistResponse = expectBody<ArtistResponse>().returnResult().responseBody!!

    private fun WebTestClient.ResponseSpec.detail(): String =
        expectBody()
            .returnResult()
            .responseBody!!
            .decodeToString()
}
