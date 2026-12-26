package de.norm.events.event

import de.norm.events.common.QueryParameters
import de.norm.events.common.ResponseCache
import de.norm.events.counter.Counters
import de.norm.events.counter.EventCount
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.tags.Tag
import org.springdoc.core.annotations.ParameterObject
import org.springframework.data.domain.Pageable
import org.springframework.data.web.PageableDefault
import org.springframework.format.annotation.DateTimeFormat
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.server.ResponseStatusException
import org.springframework.web.server.ServerWebExchange
import java.time.Clock
import java.time.LocalDate

/**
 * Public read API for events. Every endpoint reads through [ResponseCache], at this layer
 * because a service calling its own cached method would bypass the `@Transactional` proxy, and
 * caching is a property of the request (#269).
 */
@RestController
@RequestMapping("/api/events")
@Tag(name = "Events", description = "Public endpoints for browsing, filtering, and viewing events")
class EventController(
    private val eventService: EventService,
    /** `bff.events.served` (#415). Counts events handed out, not requests — see [BffMetrics]. */
    private val metrics: BffMetrics,
    private val cache: ResponseCache,
    /** Views and outbound clicks, with no visitor in them (#482). Outside the cache, like [metrics]. */
    private val counters: Counters,
    private val regularsRepository: RegularsRepository,
    private val clock: Clock
) {
    @GetMapping
    @Operation(
        summary = "Search events with optional filters and pagination",
        description =
            "Sort with `sort=eventDate` (the default, then the start time), `sort=startTime`, `sort=title`, `sort=pricePresale` " +
                "or `sort=createdAt,desc` (newest added first, when the importer first stored the event). Without a date range, " +
                "the list holds only events that have not ended. The first page carries `lead`, the featured event that " +
                "leads it, when one matches the filters."
    )
    suspend fun list(
        @ParameterObject
        range: EventDateRangeParams,
        @ParameterObject
        filters: EventFilterParams,
        @ParameterObject
        @PageableDefault(size = 20, sort = ["eventDate"])
        pageable: Pageable,
        exchange: ServerWebExchange
    ): EventListPage {
        SEARCH_PARAMS.rejectUnknownIn(exchange)
        val filter = range.filter(filters)
        // The meter counts what is handed out, so it stays outside the cache. Only the first page has a
        // lead (#1262): a pick on every page would lead each one.
        return cache
            .get(SearchKey(filter, pageable)) {
                EventListPage.of(eventService.search(filter, pageable), if (pageable.pageNumber == 0) eventService.lead(filter) else null)
            }.also { metrics.recordServed(BffMetrics.ENDPOINT_SEARCH, it.content.size) }
    }

    @GetMapping("/today")
    @Operation(summary = "Get today's events")
    suspend fun today(exchange: ServerWebExchange): List<EventSummaryResponse> {
        NO_PARAMS.rejectUnknownIn(exchange)
        // Keyed on the date rather than left to the TTL, so the answer changes at midnight.
        return cache
            .get(TodayKey(LocalDate.now(clock))) { eventService.today() }
            .also { metrics.recordServed(BffMetrics.ENDPOINT_TODAY, it.size) }
    }

    @GetMapping("/calendar")
    @Operation(summary = "Get events within an inclusive date range for the calendar view, with the same optional filters as the search endpoint")
    suspend fun calendar(
        @Parameter(description = "Range start date (inclusive), ISO-8601.", required = true)
        @RequestParam
        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
        from: LocalDate,
        @Parameter(description = "Range end date (inclusive), ISO-8601. Must not precede 'from' or exceed 92 days from it.", required = true)
        @RequestParam
        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
        to: LocalDate,
        @ParameterObject
        filters: EventFilterParams,
        exchange: ServerWebExchange
    ): List<EventSummaryResponse> {
        CALENDAR_PARAMS.rejectUnknownIn(exchange)
        val filter = filters.toFilter()
        return cache
            .get(CalendarKey(from, to, filter)) { eventService.calendar(from, to, filter) }
            .also { metrics.recordServed(BffMetrics.ENDPOINT_CALENDAR, it.size) }
    }

    @GetMapping("/{slug}")
    @Operation(summary = "Get a single event by slug")
    suspend fun findBySlug(
        @Parameter(description = "Unique event slug (format: {date}-{venue}-{title}).", example = "2026-06-18-lido-sam-prekop-john-mcentire", required = true)
        @PathVariable slug: String,
        @Parameter(hidden = true)
        @RequestHeader(HttpHeaders.USER_AGENT, required = false)
        userAgent: String?
    ): EventDetailResponse =
        detail(slug).also {
            metrics.recordServed(BffMetrics.ENDPOINT_DETAIL, 1)
            counters.view(it.core.id, userAgent)
        }

    @PostMapping("/{slug}/outbound")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(
        summary = "Count a click on an event's ticket or source link",
        description =
            "The site sends it as a beacon when a visitor follows the link; the link itself goes straight to the shop. " +
                "Adds one to a count per event, day and shop host, and stores nothing about the visitor (#482). " +
                "The host is read from the stored link, never from the request. 404 when the slug is unknown."
    )
    suspend fun outbound(
        @Parameter(description = "Slug of the event.", example = "2026-06-18-lido-sam-prekop-john-mcentire", required = true)
        @PathVariable slug: String,
        @Parameter(description = "Which link was followed: `TICKET` or `SOURCE`.", required = true)
        @RequestParam link: OutboundLink,
        @Parameter(hidden = true)
        @RequestHeader(HttpHeaders.USER_AGENT, required = false)
        userAgent: String?,
        exchange: ServerWebExchange
    ) {
        OUTBOUND_PARAMS.rejectUnknownIn(exchange)
        val event = detail(slug)
        val url = (if (link == OutboundLink.TICKET) event.ticketUrl else event.sourceUrl) ?: return
        counters.click(event.core.id, link.count, url, userAgent)
    }

    private suspend fun detail(slug: String): EventDetailResponse = cache.get(DetailKey(slug)) { eventService.findBySlug(slug) }

    @GetMapping("/{slug}/related")
    @Operation(
        summary = "Get upcoming events like one event",
        description =
            "Up to four events that have not ended and share artists, the venue or genre tags with the event, " +
                "best match first. A shared artist counts most, then the venue, then each shared genre tag. " +
                "Empty when nothing matches; 404 when the slug is unknown."
    )
    suspend fun related(
        @Parameter(description = "Slug of the event to match.", example = "2026-06-18-lido-sam-prekop-john-mcentire", required = true)
        @PathVariable slug: String,
        exchange: ServerWebExchange
    ): List<EventSummaryResponse> {
        NO_PARAMS.rejectUnknownIn(exchange)
        return cache
            .get(RelatedKey(slug)) { eventService.related(slug) }
            .also { metrics.recordServed(BffMetrics.ENDPOINT_RELATED, it.size) }
    }

    @GetMapping("/regulars")
    @Operation(
        summary = "Get the acts a promoter or a venue keeps booking, or the promoters and venues an act keeps playing",
        description =
            "Give exactly one of `promoter`, `venue` and `artist`. With `promoter` or `venue`, up to 8 acts who played its " +
                "nights in at least 2 calendar months. With `artist`, up to 5 promoters (`with=promoter`, the default) or venues " +
                "(`with=venue`) whose nights it played in at least 2 months. Months, not nights, so a run of dates counts once. " +
                "Past and upcoming nights count, cancelled ones do not, and a relocated night does not count for the venue it left. " +
                "Most shared months first, then the latest shared night. A promoter credited as an act, a venue, a media partner " +
                "or a sponsor is never listed and lists no one. Empty when the slug is unknown; 400 when not exactly one subject " +
                "is given, or `with` comes without `artist` or names something else."
    )
    suspend fun regulars(
        @Parameter(description = "Slug of the promoter whose regular acts to list.", example = "puschen")
        @RequestParam(required = false)
        promoter: String?,
        @Parameter(description = "Slug of the venue whose regular acts to list.", example = "minimal-bar")
        @RequestParam(required = false)
        venue: String?,
        @Parameter(description = "Slug of the act whose regular promoters or venues to list.", example = "sam-prekop")
        @RequestParam(required = false)
        artist: String?,
        @Parameter(description = "With `artist`: `promoter` (the default) or `venue`.", example = "venue")
        @RequestParam(name = "with", required = false)
        listed: String?,
        exchange: ServerWebExchange
    ): List<RegularResponse> {
        REGULARS_PARAMS.rejectUnknownIn(exchange)
        val key = RegularsKey.of(promoter = promoter, venue = venue, artist = artist, listed = listed)
        return cache.get(key) { regularsRepository.find(key.pair, key.slug) }
    }

    private companion object {
        val REGULARS_PARAMS = QueryParameters.accepting(QueryParameters.named("promoter", "venue", "artist", "with"))

        /** The filter fields come from [EventFilterParams]; the names of [EventDateRangeParams] and paging are listed here. */
        val SEARCH_PARAMS =
            QueryParameters.accepting(
                EventFilterParams::class.java,
                QueryParameters.PAGEABLE,
                EventDateRangeParams.NAMES
            )

        /** The calendar shares the filters but pages nothing, and requires its own `from`/`to`. */
        val CALENDAR_PARAMS =
            QueryParameters.accepting(
                EventFilterParams::class.java,
                QueryParameters.named("from", "to")
            )

        /** `/today` and `/{slug}/related` take no parameters at all, so any is a mistake worth reporting. */
        val NO_PARAMS = QueryParameters.accepting()

        val OUTBOUND_PARAMS = QueryParameters.accepting(QueryParameters.named("link"))
    }
}

/** The two links of an event a visitor can follow out of the site, and what a click on each counts as. */
enum class OutboundLink(
    val count: EventCount
) {
    TICKET(EventCount.TICKET_CLICK),
    SOURCE(EventCount.SOURCE_CLICK)
}

/**
 * The cache keys this controller owns, separate types rather than one key carrying an endpoint
 * name: a data class is equal only to its own type.
 */
private data class SearchKey(
    val filter: EventFilter,
    val pageable: Pageable
)

private data class TodayKey(
    val date: LocalDate
)

private data class CalendarKey(
    val from: LocalDate,
    val to: LocalDate,
    val filter: EventFilter
)

private data class DetailKey(
    val slug: String
)

private data class RelatedKey(
    val slug: String
)

private data class RegularsKey(
    val pair: RegularsPair,
    val slug: String
) {
    companion object {
        /** The one list the parameters ask for; a 400 for any other combination. */
        fun of(
            promoter: String?,
            venue: String?,
            artist: String?,
            listed: String?
        ): RegularsKey {
            val subjects = listOf(promoter, venue, artist).map { it?.trim()?.takeIf(String::isNotEmpty) }
            val (promoterSlug, venueSlug, artistSlug) = subjects
            val wanted = listed?.trim()
            val pair =
                when {
                    subjects.count { it != null } != 1 -> null
                    promoterSlug != null -> RegularsPair.ACTS_OF_PROMOTER.takeIf { wanted == null }
                    venueSlug != null -> RegularsPair.ACTS_AT_VENUE.takeIf { wanted == null }
                    wanted == null || wanted == "promoter" -> RegularsPair.PROMOTERS_OF_ARTIST
                    wanted == "venue" -> RegularsPair.VENUES_OF_ARTIST
                    else -> null
                } ?: throw ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Give exactly one of 'promoter', 'venue' and 'artist', and 'with' (promoter or venue) only beside 'artist'"
                )
            return RegularsKey(pair, requireNotNull(promoterSlug ?: venueSlug ?: artistSlug))
        }
    }
}
