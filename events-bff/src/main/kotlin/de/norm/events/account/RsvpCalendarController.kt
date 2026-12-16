package de.norm.events.account

import de.norm.events.common.QueryParameters
import de.norm.events.common.Site
import de.norm.events.event.BffMetrics
import de.norm.events.event.EventFilter
import de.norm.events.event.EventService
import de.norm.events.event.FollowedIds
import de.norm.events.feed.EventCalendarIcs
import de.norm.events.feed.PolledFeed
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.tags.Tag
import org.springframework.http.CacheControl
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.server.ResponseStatusException
import org.springframework.web.server.ServerWebExchange
import java.time.Clock
import java.time.LocalDate

/**
 * An account's RSVPs as an iCalendar subscription at a secret URL (#4023). "Interested" is `TENTATIVE`, "going" carries no status. A calendar app sends no
 * session, so the token in the query is the only key. It is in the query, not the path, because
 * Traefik's access log keeps the path of every 4xx and drops every query parameter, and
 * `RequestLoggingFilter` masks this route's query.
 */
@RestController
@RequestMapping(RsvpCalendarController.PATH)
@Tag(name = "Feed", description = "Feeds a reader or a calendar polls: RSS of new events, iCalendar of the coming days, with the list's filters")
class RsvpCalendarController(
    private val tokens: CalendarTokenStore,
    private val rsvps: RsvpStore,
    private val eventService: EventService,
    private val metrics: BffMetrics,
    private val clock: Clock
) {
    @GetMapping
    @Operation(
        summary =
            "Get an account's RSVPed events, from 90 days back to a year ahead, as a private iCalendar (RFC 5545) subscription. " +
                "The token comes from POST /api/me/calendar-token"
    )
    @ApiResponse(
        responseCode = "200",
        description = "The calendar",
        content = [Content(mediaType = EventCalendarIcs.CONTENT_TYPE, schema = Schema(type = "string"))]
    )
    @ApiResponse(responseCode = "404", description = "No link has this token: never made, replaced or turned off")
    suspend fun calendar(
        @Parameter(description = "The link's secret.", required = true)
        @RequestParam
        token: String,
        @Parameter(description = "Language of the entries' links and notes: en or de.", example = "de")
        @RequestParam(defaultValue = Site.DEFAULT_LOCALE)
        locale: String,
        exchange: ServerWebExchange
    ): ResponseEntity<String> {
        PARAMS.rejectUnknownIn(exchange)
        PolledFeed.requireSupportedLocale(locale)
        val account = tokens.accountFor(SecretTokens.hash(token)) ?: throw ResponseStatusException(HttpStatus.NOT_FOUND, "No such calendar link")
        val eventIds = rsvps.eventIds(account)
        val today = LocalDate.now(clock)
        val events =
            if (eventIds.isEmpty()) {
                emptyList()
            } else {
                val filter = EventFilter(followed = FollowedIds(emptyList(), emptyList(), emptyList(), eventIds))
                eventService.upcoming(filter, today.minusDays(DAYS_BACK), today.plusDays(DAYS_AHEAD), MAX_EVENTS)
            }
        metrics.recordServed(BffMetrics.ENDPOINT_RSVP_CALENDAR_FEED, events.size)
        val interested = if (events.isEmpty()) emptySet() else rsvps.list(account).filter { it.status == RsvpStatus.INTERESTED }.mapTo(HashSet()) { it.slug }
        val body = EventCalendarIcs.render(locale, events, NAME.getValue(locale), interested)
        return PolledFeed.response(body, EventCalendarIcs.CONTENT_TYPE, PRIVATE_NO_STORE)
    }

    companion object {
        const val PATH = "/api/calendar/rsvps.ics"

        /** Past entries stay: a calendar app deletes what leaves the feed, and the history is the account's own. */
        private const val DAYS_BACK = 90L
        private const val DAYS_AHEAD = 365L

        /** The bound of the public subscription. */
        private const val MAX_EVENTS = 500

        private val NAME = mapOf("en" to "My calendar", "de" to "Mein Kalender")

        /** The answer is one account's, so no cache may keep it. Set here, so the cache filter leaves it. */
        private val PRIVATE_NO_STORE: CacheControl = CacheControl.noStore().cachePrivate()

        private val PARAMS = QueryParameters.accepting(QueryParameters.named("token", "locale"))
    }
}
