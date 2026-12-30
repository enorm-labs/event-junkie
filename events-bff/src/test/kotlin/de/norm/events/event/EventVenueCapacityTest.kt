package de.norm.events.event

import de.norm.events.BaseControllerTest
import de.norm.events.common.BERLIN
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.springframework.r2dbc.core.await
import java.time.LocalDate

/** An event's embedded venue carries its capacity and size class, so the home page can pick a small room in the browser (#2722, #7785). */
class EventVenueCapacityTest : BaseControllerTest() {
    @Test
    fun `the embedded venue carries its capacity, and null where none is known`(): Unit =
        runBlocking {
            val today = LocalDate.now(BERLIN)
            val small = insertVenue("Schokoladen", "schokoladen")
            val unknown = insertVenue("Somewhere", "somewhere")
            databaseClient.sql("UPDATE events.venue SET capacity = 120 WHERE id = $small").await()
            insertEvent(small, "Small Gig", "small-gig", today)
            insertEvent(unknown, "Unknown Gig", "unknown-gig", today)

            listOf("/events", "/events/today").forEach { uri ->
                val root = if (uri == "/events") "$.content" else "$"
                webTestClient
                    .get()
                    .uri(uri)
                    .exchange()
                    .expectStatus()
                    .isOk
                    .expectBody()
                    .jsonPath("$root[?(@.slug == 'small-gig')].venue.capacity")
                    .isEqualTo(listOf(120))
                    .jsonPath("$root[?(@.slug == 'unknown-gig')].venue.capacity")
                    .isEqualTo(listOf(null))
            }
        }

    @Test
    fun `the size class comes from the capacity where one is set, else from the stored class`(): Unit =
        runBlocking {
            val today = LocalDate.now(BERLIN)
            val hall = insertVenue("Columbiahalle", "columbiahalle")
            val bar = insertVenue("Bar", "bar")
            val unknown = insertVenue("Somewhere", "somewhere")
            databaseClient.sql("UPDATE events.venue SET capacity = 3500 WHERE id = $hall").await()
            databaseClient.sql("UPDATE events.venue SET size_class = 'small' WHERE id = $bar").await()
            insertEvent(hall, "Big Gig", "big-gig", today)
            insertEvent(bar, "Bar Gig", "bar-gig", today)
            insertEvent(unknown, "Unknown Gig", "unknown-gig", today)

            webTestClient
                .get()
                .uri("/events/today")
                .exchange()
                .expectStatus()
                .isOk
                .expectBody()
                .jsonPath("$[?(@.slug == 'big-gig')].venue.sizeClass")
                .isEqualTo(listOf("large"))
                .jsonPath("$[?(@.slug == 'bar-gig')].venue.sizeClass")
                .isEqualTo(listOf("small"))
                .jsonPath("$[?(@.slug == 'unknown-gig')].venue.sizeClass")
                .isEqualTo(listOf(null))
        }
}
