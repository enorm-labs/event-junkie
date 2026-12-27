package de.norm.events.common

import de.norm.events.BaseControllerTest
import de.norm.events.event.EventRequestFixtures
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.reactor.awaitSingle
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.springframework.test.web.reactive.server.WebTestClient
import org.springframework.test.web.reactive.server.expectBody
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import tools.jackson.databind.node.ObjectNode

/** `?dryRun=true` on a PATCH (#7511): the answer the write gives, and nothing stored. */
class PatchDryRunTest : BaseControllerTest() {
    private val json = JsonMapper.builder().build()

    @Test
    fun `an event dry run answers as the write does, pins included, and stores nothing`() {
        val venue = createVenue("Dry Run Venue")
        val id =
            post("/api/admin/events", EventRequestFixtures.create(venueId = venue.id, sourceId = "test:dry-run"))
                .get("id")
                .asLong()
        val uri = "/api/admin/events/$id"
        val before = get(uri)

        val dryRun = patch("$uri?dryRun=true", """{"eventDate":"2026-01-02"}""")
        dryRun.get("eventDate").asString() shouldBe "2026-01-02"
        dryRun.get("pinnedFields").let { pins -> (0 until pins.size()).map { pins.get(it).asString() } } shouldContain "eventDate"
        get(uri) shouldBe before
        changeRows(id) shouldBe 0

        patch(uri, """{"eventDate":"2026-01-02"}""").withoutTimestamps() shouldBe dryRun.withoutTimestamps()
        changeRows(id) shouldBe 1
    }

    @Test
    fun `a venue dry run answers as the write does and stores nothing`() {
        val uri = "/api/admin/venues/${createVenue("Dry Run Venue Two").id}"
        val before = get(uri)

        val dryRun = patch("$uri?dryRun=true", """{"city":"Potsdam"}""")
        dryRun.get("city").asString() shouldBe "Potsdam"
        get(uri) shouldBe before

        patch(uri, """{"city":"Potsdam"}""").withoutTimestamps() shouldBe dryRun.withoutTimestamps()
    }

    @Test
    fun `an artist dry run answers as the write does, the name pin included, and stores nothing`() {
        val uri = "/api/admin/artists/${createArtist("Dry Run Artist").id}"
        val before = get(uri)

        val dryRun = patch("$uri?dryRun=true", """{"name":"Dry Run Artist Renamed"}""")
        dryRun.get("namePinned").asBoolean() shouldBe true
        get(uri) shouldBe before

        patch(uri, """{"name":"Dry Run Artist Renamed"}""").withoutTimestamps() shouldBe dryRun.withoutTimestamps()
    }

    private fun get(uri: String): JsonNode =
        read(
            webTestClient
                .get()
                .uri(uri)
                .exchange()
                .expectStatus()
                .isOk
        )

    private fun patch(
        uri: String,
        body: String
    ): JsonNode =
        read(
            webTestClient
                .patch()
                .uri(uri)
                .header("Content-Type", "application/json")
                .bodyValue(body)
                .exchange()
                .expectStatus()
                .isOk
        )

    private fun post(
        uri: String,
        body: Any
    ): JsonNode =
        read(
            webTestClient
                .post()
                .uri(uri)
                .bodyValue(body)
                .exchange()
                .expectStatus()
                .isCreated
        )

    private fun read(spec: WebTestClient.ResponseSpec): JsonNode = json.readTree(spec.expectBody<String>().returnResult().responseBody!!)

    /** The write stamps `updatedAt` when it commits, which a dry run never does. */
    private fun JsonNode.withoutTimestamps(): JsonNode = (deepCopy() as ObjectNode).apply { remove("updatedAt") }

    private fun changeRows(eventId: Long): Long =
        runBlocking {
            databaseClient
                .sql("SELECT count(*) AS n FROM events.event_change WHERE event_id = :id")
                .bind("id", eventId)
                .map { row -> requireNotNull(row.get("n", Long::class.javaObjectType)) }
                .one()
                .awaitSingle()
        }
}
