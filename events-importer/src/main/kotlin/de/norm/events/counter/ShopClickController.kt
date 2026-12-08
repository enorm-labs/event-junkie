package de.norm.events.counter

import de.norm.events.common.BERLIN
import de.norm.events.common.required
import io.github.oshai.kotlinlogging.KotlinLogging
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.tags.Tag
import kotlinx.coroutines.flow.toList
import org.springframework.http.HttpStatus
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.r2dbc.core.flow
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.server.ResponseStatusException
import java.time.Clock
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

@Schema(description = "One count with no event in one day")
data class DailyCountResponse(
    @Schema(description = "The day, in Berlin.", example = "2026-12-08")
    val day: LocalDate,
    @Schema(description = "What is counted: SEARCH_NO_RESULT, SHARE, ADD_TO_CALENDAR, CALENDAR_SUBSCRIBE or LISTEN_LINK.", example = "SHARE")
    val kind: String,
    @Schema(description = "How often, by visitors in a browser.", example = "7")
    val count: Long
)

/**
 * The outbound clicks per shop and month (#482), the number the affiliate question in #480 needs. The BFF writes them
 * to `counters.shop_monthly` (V335), which keeps no event and no visitor and is not deleted.
 */
@RestController
@RequestMapping("/api/admin/counters")
@Tag(name = "Admin: Counters", description = "Aggregate counts with no visitor in them, read only")
class ShopClickController(
    private val databaseClient: DatabaseClient,
    private val clock: Clock = Clock.system(BERLIN)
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

    /** The daily counts of `counters.daily`: searches with no result, and feature use (#6196). The BFF keeps 90 days. */
    @GetMapping("/daily")
    @Operation(summary = "Counts with no event per day and kind, latest day first, for the last `days` days")
    suspend fun daily(
        @Parameter(description = "How many days back, today included: 1 to 90.", example = "30")
        @RequestParam(defaultValue = "30") days: Int
    ): List<DailyCountResponse> {
        if (days !in 1..MAX_DAYS) throw ResponseStatusException(HttpStatus.BAD_REQUEST, "'days' must be between 1 and $MAX_DAYS")
        val since = LocalDate.now(clock.withZone(BERLIN)).minusDays(days - 1L)
        val rows =
            databaseClient
                .sql("SELECT day, kind, n FROM counters.daily WHERE day >= :since ORDER BY day DESC, kind")
                .bind("since", since)
                .map { row, _ ->
                    DailyCountResponse(
                        day = row.required("day", LocalDate::class.java),
                        kind = row.required("kind", String::class.java),
                        count = row.required("n", Long::class.javaObjectType)
                    )
                }.flow()
                .toList()
        logger.info { "Listed ${rows.size} daily count row(s) since $since" }
        return rows
    }

    private companion object {
        /** The retention of the daily rows in the BFF (`CounterRetention`). */
        const val MAX_DAYS = 90
    }
}
