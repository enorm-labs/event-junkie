package de.norm.events.event

import de.norm.events.BaseControllerTest
import de.norm.events.common.BERLIN
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.r2dbc.core.await
import java.time.LocalDate

/**
 * The type filter matches an event by its primary type or by any extra type (#6753), and lists it once.
 * The response carries the extra types beside the primary one.
 */
class EventExtraTypeFilterTest : BaseControllerTest() {
    private val today = LocalDate.now(BERLIN)

    @BeforeEach
    fun seed(): Unit =
        runBlocking {
            val venueId = insertVenue("Tipi", "tipi")
            event(venueId, "comedy-show", today, "SHOW", extras = "{COMEDY}")
            event(venueId, "plain-show", today.plusDays(1), "SHOW")
            event(venueId, "stand-up", today.plusDays(2), "COMEDY")
            // An extra equal to the primary, as only a hand-written row can hold: still listed once.
            event(venueId, "doubled", today.plusDays(3), "COMEDY", extras = "{COMEDY}")
            event(venueId, "concert", today.plusDays(4), "CONCERT")
        }

    @Test
    fun `GET events finds an event by its primary type and by its extra type, once each`() {
        mapOf(
            "eventType=COMEDY" to listOf("comedy-show", "stand-up", "doubled"),
            "eventType=SHOW" to listOf("comedy-show", "plain-show"),
            "eventType=SHOW&eventType=COMEDY" to listOf("comedy-show", "plain-show", "stand-up", "doubled"),
            "eventType=CONCERT" to listOf("concert"),
            "eventType=READING" to emptyList()
        ).forEach { (query, slugs) -> expectSlugs("/events?$query", slugs) }
    }

    @Test
    fun `GET events calendar finds an event by its extra type`() {
        webTestClient
            .get()
            .uri("/events/calendar?from=$today&to=${today.plusDays(7)}&eventType=COMEDY")
            .exchange()
            .expectStatus()
            .isOk
            .expectBody()
            .jsonPath("$[*].slug")
            .isEqualTo(listOf("comedy-show", "stand-up", "doubled"))
    }

    @Test
    fun `the list and the detail carry the extra types, and an event with none carries an empty list`() {
        webTestClient
            .get()
            .uri("/events/comedy-show")
            .exchange()
            .expectStatus()
            .isOk
            .expectBody()
            .jsonPath("$.eventType")
            .isEqualTo("SHOW")
            .jsonPath("$.extraEventTypes")
            .isEqualTo(listOf("COMEDY"))
        webTestClient
            .get()
            .uri("/events?eventType=SHOW")
            .exchange()
            .expectStatus()
            .isOk
            .expectBody()
            .jsonPath("$.content[?(@.slug == 'plain-show')].extraEventTypes[*]")
            .isEmpty
    }

    private suspend fun event(
        venueId: Long,
        slug: String,
        date: LocalDate,
        type: String,
        extras: String = "{}"
    ) {
        val id = insertEvent(venueId, slug, slug, date, eventType = type)
        databaseClient
            .sql("UPDATE events.event SET extra_event_types = CAST(:extras AS text[]) WHERE id = :id")
            .bind("id", id)
            .bind("extras", extras)
            .await()
    }
}
