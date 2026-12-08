package de.norm.events.counter

import de.norm.events.BaseControllerTest
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.r2dbc.core.await

/** The operator's clicks per shop and month (#482), for the affiliate question in #480. */
class ShopClickControllerTest : BaseControllerTest() {
    @BeforeEach
    fun seed(): Unit =
        runBlocking {
            sql("TRUNCATE TABLE counters.shop_monthly")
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

    private suspend fun sql(statement: String) = databaseClient.sql(statement).await()
}
