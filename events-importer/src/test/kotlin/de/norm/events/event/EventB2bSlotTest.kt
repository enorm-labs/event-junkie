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

/** A hand edit sets, keeps and clears an act's `b2b` slot (#6080), and keeps a featuring's join (#5751). */
class EventB2bSlotTest : BaseControllerTest() {
    @Test
    fun `PATCH pairs both acts of a night into slot 1 and pins the lineup`() {
        val (event, first, second) = nightOfTwo("test:b2b-pair")

        val answer =
            send("PATCH", event.id, """{"artists":[${act(first, 0, slot = "1")},${act(second, 1, slot = "1")}]}""")
                .expectStatus()
                .isOk
                .expectBody<EventResponse>()
                .returnResult()
                .responseBody!!

        answer.slots() shouldBe mapOf(first to 1, second to 1)
        getEvent(event.id).slots() shouldBe mapOf(first to 1, second to 1)
        getEvent(event.id).joins() shouldBe mapOf(first to SlotJoin.B2B, second to SlotJoin.B2B)
        getEvent(event.id).pinnedFields shouldBe listOf("lineup")
    }

    @Test
    fun `a save that leaves the slot out keeps a featuring, and one that sends it keeps it too`() {
        val (event, first, second) = nightOfTwo("test:feat-keep")
        storeSlot(event.id, 1, SlotJoin.FEAT)

        send("PUT", event.id, putBody(event, "${act(first, 0)},${act(second, 1)}")).expectStatus().isOk
        getEvent(event.id).joins() shouldBe mapOf(first to SlotJoin.FEAT, second to SlotJoin.FEAT)

        send("PATCH", event.id, """{"artists":[${act(first, 0, slot = "1")},${act(second, 1, slot = "1")}]}""").expectStatus().isOk
        getEvent(event.id).also {
            it.joins() shouldBe mapOf(first to SlotJoin.FEAT, second to SlotJoin.FEAT)
            it.pinnedFields shouldBe emptyList()
        }
    }

    @Test
    fun `a PUT that leaves the slot out keeps an imported pairing and pins nothing`() {
        val (event, first, second) = nightOfTwo("test:b2b-keep")
        storeSlot(event.id, 1)

        send("PUT", event.id, putBody(event, "${act(first, 0)},${act(second, 1)}")).expectStatus().isOk

        getEvent(event.id).also {
            it.slots() shouldBe mapOf(first to 1, second to 1)
            it.pinnedFields shouldBe emptyList()
        }
    }

    @Test
    fun `an explicit null clears the slot, and the partner left alone loses it too`() {
        val (event, first, second) = nightOfTwo("test:b2b-clear")
        storeSlot(event.id, 1)

        send("PATCH", event.id, """{"artists":[${act(first, 0, slot = "null")},${act(second, 1)}]}""").expectStatus().isOk

        getEvent(event.id).also {
            it.slots() shouldBe mapOf(first to null, second to null)
            it.pinnedFields shouldBe listOf("lineup")
        }
    }

    @Test
    fun `a slot with one act is cleared, and the slots left are numbered from 1`() {
        val (event, first, second) = nightOfTwo("test:b2b-one")

        send("PATCH", event.id, """{"artists":[${act(first, 0, slot = "3")},${act(second, 1)}]}""").expectStatus().isOk
        getEvent(event.id).slots() shouldBe mapOf(first to null, second to null)

        send("PATCH", event.id, """{"artists":[${act(first, 0, slot = "4")},${act(second, 1, slot = "4")}]}""").expectStatus().isOk
        getEvent(event.id).slots() shouldBe mapOf(first to 1, second to 1)
    }

    @Test
    fun `a slot whose acts play on two stages is cleared`() {
        val (event, first, second) = nightOfTwo("test:b2b-stages")

        send(
            "PATCH",
            event.id,
            """{"artists":[${act(first, 0, slot = "1", stage = "Saal")},${act(second, 1, slot = "1", stage = "Garten")}]}"""
        ).expectStatus().isOk

        getEvent(event.id).slots() shouldBe mapOf(first to null, second to null)
    }

    @Test
    fun `a pairing sent as stored pins nothing`() {
        val (event, first, second) = nightOfTwo("test:b2b-same")
        storeSlot(event.id, 1)

        send("PATCH", event.id, """{"artists":[${act(first, 0, slot = "1")},${act(second, 1, slot = "1")}]}""").expectStatus().isOk

        getEvent(event.id).pinnedFields shouldBe emptyList()
    }

    private fun act(
        artistId: Long,
        billingOrder: Int,
        slot: String? = null,
        stage: String? = null
    ): String {
        val stageField = stage?.let { ""","stage":"$it"""" }.orEmpty()
        val slotField = slot?.let { ""","slot":$it""" }.orEmpty()
        return """{"artistId":$artistId,"role":"DJ","billingOrder":$billingOrder$stageField$slotField}"""
    }

    private fun putBody(
        event: EventResponse,
        artists: String
    ): String =
        """{"venueId":${event.venueId},"title":"${event.title}","eventType":"${event.eventType}","eventDate":"${event.eventDate}",""" +
            """"sourceId":"${event.sourceId}","artists":[$artists]}"""

    private fun EventResponse.slots(): Map<Long, Int?> = artists.associate { it.artistId to it.slot }

    private fun EventResponse.joins(): Map<Long, SlotJoin?> = artists.associate { it.artistId to it.slotJoin }

    /** Sets [slot] and its [join] on every act of event [eventId], as the import stores a `b2b` (#5745) or a featuring (#5751). */
    private fun storeSlot(
        eventId: Long,
        slot: Int,
        join: SlotJoin = SlotJoin.B2B
    ) = runBlocking {
        databaseClient
            .sql("UPDATE events.event_artist SET slot = :slot, slot_join = :join WHERE event_id = :event")
            .bind("slot", slot)
            .bind("join", join.name)
            .bind("event", eventId)
            .await()
    }

    private fun send(
        method: String,
        id: Long,
        body: String
    ): WebTestClient.ResponseSpec =
        (if (method == "PUT") webTestClient.put() else webTestClient.patch())
            .uri("/api/admin/events/$id")
            .bodyValue(body)
            .header("Content-Type", "application/json")
            .exchange()

    /** An event with two DJs, unpaired and unpinned, and the two artist ids. */
    private fun nightOfTwo(sourceId: String): Triple<EventResponse, Long, Long> {
        val venue =
            webTestClient
                .post()
                .uri("/api/admin/venues")
                .bodyValue(VenueRequestFixtures.create(name = sourceId))
                .exchange()
                .expectStatus()
                .isCreated
                .expectBody<VenueResponse>()
                .returnResult()
                .responseBody!!
        val (first, second) = listOf("Alarico", "Kenji Hina").map { createArtist("$it $sourceId") }
        val event =
            webTestClient
                .post()
                .uri("/api/admin/events")
                .bodyValue(
                    EventRequestFixtures.create(
                        venueId = venue.id,
                        sourceId = sourceId,
                        eventType = EventType.PARTY,
                        artists =
                            listOf(
                                EventArtistRequest(artistId = first, role = ArtistRole.DJ, billingOrder = 0),
                                EventArtistRequest(artistId = second, role = ArtistRole.DJ, billingOrder = 1)
                            )
                    )
                ).exchange()
                .expectStatus()
                .isCreated
                .expectBody<EventResponse>()
                .returnResult()
                .responseBody!!
        return Triple(event, first, second)
    }

    private fun createArtist(name: String): Long =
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
            .id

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
