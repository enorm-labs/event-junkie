package de.norm.events.event

import de.norm.events.BaseControllerTest
import de.norm.events.common.BERLIN
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.r2dbc.core.await
import java.time.LocalDate

/**
 * `sizeClass` filters events by their venue's effective size class (#7789): the capacity decides where it is set, else the
 * curated class. A venue with neither matches no size.
 */
class EventSizeClassFilterTest : BaseControllerTest() {
    private val today = LocalDate.now(BERLIN)

    @BeforeEach
    fun seed(): Unit =
        runBlocking {
            listOf(
                Triple("at-250", 250, null),
                Triple("at-251", 251, null),
                Triple("at-999", 999, null),
                Triple("at-1000", 1000, null),
                Triple("class-small", null, "small"),
                Triple("class-large", null, "large"),
                Triple("neither", null, null)
            ).forEachIndexed { day, (slug, capacity, sizeClass) ->
                val venue = insertVenue(slug, slug)
                size(venue, capacity, sizeClass)
                insertEvent(venue, "$slug-night", "$slug-night", today.plusDays(day.toLong()))
            }
        }

    @Test
    fun `GET events filters by the effective size class, and a venue with neither matches none`() {
        mapOf(
            "sizeClass=small" to listOf("at-250-night", "class-small-night"),
            "sizeClass=SMALL" to listOf("at-250-night", "class-small-night"),
            "sizeClass=medium" to listOf("at-251-night", "at-999-night"),
            "sizeClass=large" to listOf("at-1000-night", "class-large-night"),
            "sizeClass=small&sizeClass=large" to listOf("at-250-night", "at-1000-night", "class-small-night", "class-large-night"),
            "sizeClass=huge" to emptyList()
        ).forEach { (query, slugs) -> expectSlugs("/events?$query", slugs) }
    }

    @Test
    fun `GET events without a size lists the venue with neither`() {
        expectSlugs(
            "/events",
            listOf(
                "at-250-night",
                "at-251-night",
                "at-999-night",
                "at-1000-night",
                "class-small-night",
                "class-large-night",
                "neither-night"
            )
        )
    }

    @Test
    fun `GET events calendar filters by the size class`() {
        webTestClient
            .get()
            .uri("/events/calendar?from=$today&to=${today.plusDays(7)}&sizeClass=medium")
            .exchange()
            .expectStatus()
            .isOk
            .expectBody()
            .jsonPath("$[*].slug")
            .isEqualTo(listOf("at-251-night", "at-999-night"))
    }

    private suspend fun size(
        venueId: Long,
        capacity: Int?,
        sizeClass: String?
    ) {
        var spec =
            databaseClient
                .sql("UPDATE events.venue SET capacity = :capacity, size_class = :sizeClass WHERE id = :id")
                .bind("id", venueId)
        spec = capacity?.let { spec.bind("capacity", it) } ?: spec.bindNull("capacity", Int::class.javaObjectType)
        spec = sizeClass?.let { spec.bind("sizeClass", it) } ?: spec.bindNull("sizeClass", String::class.java)
        spec.await()
    }
}
