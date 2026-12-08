package de.norm.events.counter

import de.norm.events.BaseControllerTest
import de.norm.events.common.BERLIN
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.r2dbc.core.await
import java.time.LocalDate

/** The operator's clicks per shop and month (#482), and the daily counts with no event (#6197). */
class ShopClickControllerTest : BaseControllerTest() {
    @BeforeEach
    fun seed(): Unit =
        runBlocking {
            sql("TRUNCATE TABLE counters.shop_monthly, counters.daily")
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

    private suspend fun sql(statement: String) = databaseClient.sql(statement).await()
}
