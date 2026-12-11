package de.norm.events.counter

import de.norm.events.EVENTS_SCHEMA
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

@Schema(description = "The views and outbound clicks of one event, summed over a window of days")
data class EventCountsResponse(
    @Schema(description = "The event's id.", example = "4711")
    val eventId: Long,
    @Schema(description = "The event's slug, or null when the event is gone.", example = "2026-12-12-band-at-lido")
    val slug: String?,
    @Schema(description = "The event's title, or null when the event is gone.", example = "Band")
    val title: String?,
    @Schema(description = "The event's date, or null when the event is gone.", example = "2026-12-12")
    val eventDate: LocalDate?,
    @Schema(description = "The venue's name, or null when the event is gone.", example = "Lido")
    val venue: String?,
    @Schema(description = "Detail reads by visitors in a browser.", example = "120")
    val views: Long,
    @Schema(description = "Clicks on the ticket link.", example = "14")
    val ticketClicks: Long,
    @Schema(description = "Clicks on the source link.", example = "3")
    val sourceClicks: Long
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

    /** The events with the most views and clicks in `counters.event_daily`, for `/traffic` (#482). */
    @GetMapping("/events")
    @Operation(summary = "The events with the most views, then clicks, summed over the last `days` days")
    suspend fun events(
        @Parameter(description = "How many days back, today included: 1 to 90.", example = "7")
        @RequestParam(defaultValue = "7") days: Int,
        @Parameter(description = "How many events: 1 to 100.", example = "20")
        @RequestParam(defaultValue = "20") limit: Int
    ): List<EventCountsResponse> {
        if (days !in 1..MAX_DAYS) throw ResponseStatusException(HttpStatus.BAD_REQUEST, "'days' must be between 1 and $MAX_DAYS")
        if (limit !in 1..MAX_LIMIT) throw ResponseStatusException(HttpStatus.BAD_REQUEST, "'limit' must be between 1 and $MAX_LIMIT")
        val since = LocalDate.now(clock.withZone(BERLIN)).minusDays(days - 1L)
        val rows =
            databaseClient
                .sql(
                    """
                    SELECT c.event_id, e.slug, e.title, e.event_date, v.name AS venue, c.views, c.ticket_clicks, c.source_clicks
                    FROM (
                        SELECT event_id,
                               COALESCE(SUM(n) FILTER (WHERE kind = 'VIEW'), 0)::BIGINT         AS views,
                               COALESCE(SUM(n) FILTER (WHERE kind = 'TICKET_CLICK'), 0)::BIGINT AS ticket_clicks,
                               COALESCE(SUM(n) FILTER (WHERE kind = 'SOURCE_CLICK'), 0)::BIGINT AS source_clicks
                        FROM counters.event_daily
                        WHERE day >= :since
                        GROUP BY event_id
                    ) c
                    LEFT JOIN $EVENTS_SCHEMA.event e ON e.id = c.event_id
                    LEFT JOIN $EVENTS_SCHEMA.venue v ON v.id = e.venue_id
                    ORDER BY c.views DESC, c.ticket_clicks + c.source_clicks DESC, c.event_id
                    LIMIT :limit
                    """.trimIndent()
                ).bind("since", since)
                .bind("limit", limit)
                .map { row, _ ->
                    EventCountsResponse(
                        eventId = row.required("event_id", Long::class.javaObjectType),
                        slug = row.get("slug", String::class.java),
                        title = row.get("title", String::class.java),
                        eventDate = row.get("event_date", LocalDate::class.java),
                        venue = row.get("venue", String::class.java),
                        views = row.required("views", Long::class.javaObjectType),
                        ticketClicks = row.required("ticket_clicks", Long::class.javaObjectType),
                        sourceClicks = row.required("source_clicks", Long::class.javaObjectType)
                    )
                }.flow()
                .toList()
        logger.info { "Listed ${rows.size} event count row(s) since $since" }
        return rows
    }

    private companion object {
        /** The retention of the daily rows in the BFF (`CounterRetention`). */
        const val MAX_DAYS = 90
        const val MAX_LIMIT = 100
    }
}
