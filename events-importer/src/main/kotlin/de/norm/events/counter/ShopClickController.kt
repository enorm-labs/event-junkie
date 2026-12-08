package de.norm.events.counter

import de.norm.events.common.required
import io.github.oshai.kotlinlogging.KotlinLogging
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.tags.Tag
import kotlinx.coroutines.flow.toList
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.r2dbc.core.flow
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.time.LocalDate

private val logger = KotlinLogging.logger {}

@Schema(description = "The clicks on ticket and source links to one shop host in one month")
data class ShopClicksResponse(
    @Schema(description = "The month, as its first day in Berlin.", example = "2026-12-01")
    val month: LocalDate,
    @Schema(description = "The host of the links, without `www.`.", example = "eventim.de")
    val shopHost: String,
    @Schema(description = "Clicks by visitors in a browser. Crawlers are not counted.", example = "42")
    val clicks: Long
)

/**
 * The outbound clicks per shop and month (#482), the number the affiliate question in #480 needs. The BFF writes them
 * to `counters.shop_monthly` (V335), which keeps no event and no visitor and is not deleted.
 */
@RestController
@RequestMapping("/api/admin/counters")
@Tag(name = "Admin: Counters", description = "Aggregate counts with no visitor in them, read only")
class ShopClickController(
    private val databaseClient: DatabaseClient
) {
    @GetMapping("/shops")
    @Operation(summary = "Clicks per shop host and month, latest month first, most clicks first")
    suspend fun shops(): List<ShopClicksResponse> {
        val rows =
            databaseClient
                .sql("SELECT month, shop_host, n FROM counters.shop_monthly ORDER BY month DESC, n DESC, shop_host")
                .map { row, _ ->
                    ShopClicksResponse(
                        month = row.required("month", LocalDate::class.java),
                        shopHost = row.required("shop_host", String::class.java),
                        clicks = row.required("n", Long::class.javaObjectType)
                    )
                }.flow()
                .toList()
        logger.info { "Listed ${rows.size} shop click row(s)" }
        return rows
    }
}
