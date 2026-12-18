package de.norm.events.event

import de.norm.events.BaseControllerTest
import de.norm.events.common.BERLIN
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import java.time.LocalDate

/** `fold` and `folded` on `GET /events` (#6906): the long runs a day list moves into its block, left out or alone. */
class EventFoldTest : BaseControllerTest() {
    private val day: LocalDate = LocalDate.now(BERLIN).plusDays(5)

    private suspend fun seed() {
        val venue = insertVenue("Fold Hall", "fold-hall")
        // Folds: 9 days, opened before the day, 3 days left.
        insertEvent(venue, "Folds", "folds", day.minusDays(5), endDate = day.plusDays(3))
        // 8 calendar days is longer than 7: folds.
        insertEvent(venue, "Eight Days", "eight-days", day.minusDays(4), endDate = day.plusDays(3))
        // 7 calendar days is not a long run.
        insertEvent(venue, "Seven Days", "seven-days", day.minusDays(3), endDate = day.plusDays(3))
        // 2 days left: closing, a card again.
        insertEvent(venue, "Closing", "closing", day.minusDays(20), endDate = day.plusDays(2))
        // Opens on the day: a card on its opening day.
        insertEvent(venue, "Opening", "opening", day, endDate = day.plusDays(30))
        insertEvent(venue, "One Night", "one-night", day)
    }

    private fun slugs(uri: String): List<String> {
        var slugs: List<String> = emptyList()
        webTestClient
            .get()
            .uri(uri)
            .exchange()
            .expectStatus()
            .isOk
            .expectBody()
            .jsonPath("$.content[*].slug")
            .value<List<String>> { slugs = it }
        return slugs
    }

    @Test
    fun `fold leaves out the runs that fold on the day, and folded returns only them`(): Unit =
        runBlocking {
            seed()
            val range = "from=$day&to=$day&running=true"

            slugs("/events?$range") shouldContainExactlyInAnyOrder
                listOf("folds", "eight-days", "seven-days", "closing", "opening", "one-night")
            slugs("/events?$range&fold=$day") shouldContainExactlyInAnyOrder
                listOf("seven-days", "closing", "opening", "one-night")
            slugs("/events?$range&fold=$day&folded=true") shouldContainExactlyInAnyOrder listOf("folds", "eight-days")
        }

    @Test
    fun `the page and its total count only what does not fold`(): Unit =
        runBlocking {
            seed()
            webTestClient
                .get()
                .uri("/events?from=$day&to=$day&running=true&fold=$day&size=2")
                .exchange()
                .expectStatus()
                .isOk
                .expectBody()
                .jsonPath("$.totalElements")
                .isEqualTo(4)
        }

    @Test
    fun `folded without fold is a 400, and the calendar rejects both`(): Unit =
        runBlocking {
            listOf("/events?folded=true", "/events/calendar?from=$day&to=$day&fold=$day", "/events/calendar?from=$day&to=$day&folded=true")
                .forEach { uri ->
                    webTestClient
                        .get()
                        .uri(uri)
                        .exchange()
                        .expectStatus()
                        .isBadRequest
                }
        }

    @Test
    fun `the numbers match the frontend's lib longRuns`() {
        // events-frontend/src/lib/longRuns.ts: LONG_RUN_DAYS and CLOSING_DAYS.
        LongRuns.LONG_RUN_DAYS shouldBe 7
        LongRuns.CLOSING_DAYS shouldBe 3
    }
}
