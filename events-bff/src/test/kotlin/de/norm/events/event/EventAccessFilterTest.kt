package de.norm.events.event

import de.norm.events.BaseControllerTest
import de.norm.events.common.BERLIN
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.r2dbc.core.await
import java.time.LocalDate

/**
 * `wheelchair` and `access` filter events by their venue's access tags (#7490), as `/venues` reads them (#7094). A venue
 * without access tags matches neither: we know nothing about it, and unknown is not accessible.
 */
class EventAccessFilterTest : BaseControllerTest() {
    private val today = LocalDate.now(BERLIN)

    @BeforeEach
    fun seed(): Unit =
        runBlocking {
            val stepFree = insertVenue("Hall", "hall")
            val partly = insertVenue("Cellar", "cellar")
            val stairs = insertVenue("Loft", "loft")
            val unknown = insertVenue("Bar", "bar")
            tag(stepFree, "wheelchair-accessible", "lift", "accessible-toilet")
            tag(partly, "partly-wheelchair-accessible", "accessible-toilet")
            tag(stairs, "not-wheelchair-accessible")
            insertEvent(stepFree, "hall-night", "hall-night", today)
            insertEvent(partly, "cellar-night", "cellar-night", today.plusDays(1))
            insertEvent(stairs, "loft-night", "loft-night", today.plusDays(2))
            insertEvent(unknown, "bar-night", "bar-night", today.plusDays(3))
        }

    @Test
    fun `GET events filters by the venue's wheelchair level, partial meaning at least partly`() {
        mapOf(
            "wheelchair=full" to listOf("hall-night"),
            "wheelchair=FULL" to listOf("hall-night"),
            "wheelchair=partial" to listOf("hall-night", "cellar-night"),
            "wheelchair=steps" to emptyList()
        ).forEach { (query, slugs) -> expectSlugs("/events?$query", slugs) }
    }

    @Test
    fun `GET events needs every access tag, and a venue without tags matches none`() {
        mapOf(
            "access=accessible-toilet" to listOf("hall-night", "cellar-night"),
            "access=accessible-toilet&access=lift" to listOf("hall-night"),
            "access=lift&access=lift" to listOf("hall-night"),
            "wheelchair=partial&access=lift" to listOf("hall-night"),
            "access=hearing-loop" to emptyList(),
            "access=no-such-tag" to emptyList()
        ).forEach { (query, slugs) -> expectSlugs("/events?$query", slugs) }
    }

    @Test
    fun `GET events calendar filters by the venue's access`() {
        webTestClient
            .get()
            .uri("/events/calendar?from=$today&to=${today.plusDays(7)}&wheelchair=partial&access=accessible-toilet")
            .exchange()
            .expectStatus()
            .isOk
            .expectBody()
            .jsonPath("$[*].slug")
            .isEqualTo(listOf("hall-night", "cellar-night"))
    }

    private suspend fun tag(
        venueId: Long,
        vararg tags: String
    ) = tags.forEach { tag ->
        databaseClient
            .sql("INSERT INTO events.venue_character_tag (venue_id, tag, source_url) VALUES (:id, :tag, 'https://venue.example/access')")
            .bind("id", venueId)
            .bind("tag", tag)
            .await()
    }
}
