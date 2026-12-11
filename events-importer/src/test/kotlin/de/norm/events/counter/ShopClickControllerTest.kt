package de.norm.events.counter

import de.norm.events.BaseControllerTest
import de.norm.events.common.BERLIN
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.r2dbc.core.await
import org.springframework.r2dbc.core.awaitSingle
import java.time.LocalDate

/** The operator's clicks per shop and month (#482), and the daily counts with no event (#6197). */
class ShopClickControllerTest : BaseControllerTest() {
    @BeforeEach
    fun seed(): Unit =
        runBlocking {
            sql("TRUNCATE TABLE counters.shop_monthly, counters.daily, counters.event_daily")
            sql(
                "INSERT INTO counters.shop_monthly (month, shop_host, n) VALUES " +
                    "(DATE '2026-11-01', 'eventim.de', 40), (DATE '2026-12-01', 'ra.co', 5), (DATE '2026-12-01', 'eventim.de', 12)"
            )
        }

    @Test
    fun `latest month first, most clicks first`() {
        webTestClient
            .get()
            .uri("/api/admin/counters/shops")
            .exchange()
            .expectStatus()
            .isOk
            .expectBody()
            .jsonPath("$[*].month")
            .isEqualTo(listOf("2026-12-01", "2026-12-01", "2026-11-01"))
            .jsonPath("$[*].shopHost")
            .isEqualTo(listOf("eventim.de", "ra.co", "eventim.de"))
            .jsonPath("$[*].clicks")
            .isEqualTo(listOf(12, 5, 40))
    }

    @Test
    fun `daily counts of the last days, latest day first, without the older ones`(): Unit =
        runBlocking {
            val today = LocalDate.now(BERLIN)
            sql(
                "INSERT INTO counters.daily (day, kind, n) VALUES " +
                    "(DATE '$today', 'SEARCH_NO_RESULT', 3), (DATE '${today.minusDays(1)}', 'SEARCH_NO_RESULT', 2), " +
                    "(DATE '${today.minusDays(7)}', 'SEARCH_NO_RESULT', 9)"
            )

            webTestClient
                .get()
                .uri("/api/admin/counters/daily?days=7")
                .exchange()
                .expectStatus()
                .isOk
                .expectBody()
                .jsonPath("$[*].day")
                .isEqualTo(listOf(today.toString(), today.minusDays(1).toString()))
                .jsonPath("$[*].kind")
                .isEqualTo(listOf("SEARCH_NO_RESULT", "SEARCH_NO_RESULT"))
                .jsonPath("$[*].count")
                .isEqualTo(listOf(3, 2))
        }

    @Test
    fun `a window outside 1 to 90 days is a 400`() {
        listOf(0, 91).forEach {
            webTestClient
                .get()
                .uri("/api/admin/counters/daily?days=$it")
                .exchange()
                .expectStatus()
                .isBadRequest
        }
    }

    @Test
    fun `events with the most views first, clicks summed per kind, a gone event kept with no title`(): Unit =
        runBlocking {
            val today = LocalDate.now(BERLIN)
            val eventId = insertEvent()
            sql(
                "INSERT INTO counters.event_daily (event_id, day, kind, shop_host, n) VALUES " +
                    "($eventId, DATE '$today', 'VIEW', '', 10), ($eventId, DATE '${today.minusDays(1)}', 'VIEW', '', 5), " +
                    "($eventId, DATE '$today', 'TICKET_CLICK', 'eventim.de', 2), ($eventId, DATE '$today', 'TICKET_CLICK', 'ra.co', 1), " +
                    "($eventId, DATE '$today', 'SOURCE_CLICK', '', 4), ($eventId, DATE '${today.minusDays(7)}', 'VIEW', '', 100), " +
                    "(999999, DATE '$today', 'VIEW', '', 3)"
            )

            webTestClient
                .get()
                .uri("/api/admin/counters/events?days=7")
                .exchange()
                .expectStatus()
                .isOk
                .expectBody()
                .jsonPath("$[*].eventId")
                .isEqualTo(listOf(eventId.toInt(), 999999))
                .jsonPath("$[0].title")
                .isEqualTo("Counted Band")
                .jsonPath("$[0].venue")
                .isNotEmpty
                .jsonPath("$[0].views")
                .isEqualTo(15)
                .jsonPath("$[0].ticketClicks")
                .isEqualTo(3)
                .jsonPath("$[0].sourceClicks")
                .isEqualTo(4)
                .jsonPath("$[1].title")
                .doesNotExist()
        }

    @Test
    fun `events honours the limit, and a limit or window out of range is a 400`(): Unit =
        runBlocking {
            val today = LocalDate.now(BERLIN)
            sql("INSERT INTO counters.event_daily (event_id, day, kind, n) VALUES (1, DATE '$today', 'VIEW', 2), (2, DATE '$today', 'VIEW', 1)")

            webTestClient
                .get()
                .uri("/api/admin/counters/events?limit=1")
                .exchange()
                .expectStatus()
                .isOk
                .expectBody()
                .jsonPath("$.length()")
                .isEqualTo(1)
            listOf("days=0", "days=91", "limit=0", "limit=101").forEach {
                webTestClient
                    .get()
                    .uri("/api/admin/counters/events?$it")
                    .exchange()
                    .expectStatus()
                    .isBadRequest
            }
        }

    private suspend fun sql(statement: String) = databaseClient.sql(statement).await()

    private suspend fun insertEvent(): Long {
        val venueId =
            databaseClient
                .sql("INSERT INTO events.venue (name, slug) VALUES ('Counted Venue', 'counted-venue') RETURNING id")
                .map { row, _ -> row.get("id", Number::class.java)!!.toLong() }
                .awaitSingle()
        return databaseClient
            .sql(
                "INSERT INTO events.event (venue_id, title, slug, event_date, source_id) " +
                    "VALUES ($venueId, 'Counted Band', 'counted-band', CURRENT_DATE + 7, 'counted-band') RETURNING id"
            ).map { row, _ -> row.get("id", Number::class.java)!!.toLong() }
            .awaitSingle()
    }
}
