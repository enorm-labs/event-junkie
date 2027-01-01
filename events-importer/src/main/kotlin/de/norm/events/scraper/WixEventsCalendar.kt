package de.norm.events.scraper

import de.norm.events.common.BERLIN
import org.springframework.web.util.UriComponentsBuilder
import tools.jackson.databind.JsonNode
import java.net.URI
import java.time.DateTimeException
import java.time.Instant
import java.time.YearMonth

/**
 * The calendar behind a Wix Events widget. A widget laid out as a calendar carries one [month] with about two weeks on each
 * side, and asks [monthUrl] for another month when a visitor picks it. The endpoint answers for a list widget too, which names
 * no [month].
 *
 * The endpoint answers 403 without [token], the anonymous visitor token the page gives to every reader. It is sent as the
 * `Authorization` header and is not logged, which is why this is not a data class.
 */
internal class WixEventsCalendar(
    private val componentId: String,
    val month: YearMonth?,
    val token: String
) {
    /** The endpoint's URL for [month], on the site of [pageUrl]. Without `tz` it ignores `referenceDate` and answers the current month. */
    fun monthUrl(
        pageUrl: String,
        month: YearMonth
    ): String =
        UriComponentsBuilder
            .fromUri(URI(pageUrl).resolve(MONTH_ENDPOINT))
            .queryParam("referenceDate", month.atDay(1).atStartOfDay(BERLIN).toInstant())
            .queryParam("compId", componentId)
            .queryParam("tz", BERLIN.id)
            .build()
            .encode()
            .toUriString()

    private companion object {
        const val MONTH_ENDPOINT = "/_api/wix-one-events-server/web/calendar-events/viewer"
    }
}

/** The calendar of [widget] ([WixEventsWarmupData.eventsWidget]), or null when it names no component or no token. */
internal fun wixCalendarOf(widget: JsonNode): WixEventsCalendar? {
    val componentId = widget.path("component").stringOrNull("id") ?: return null
    val month = widget.path("calendarLayout").stringOrNull("referenceDate")?.let(::berlinMonthOf)
    val token = widget.path("instance").stringOrNull("instance") ?: return null
    return WixEventsCalendar(componentId, month, token)
}

private fun berlinMonthOf(instant: String): YearMonth? =
    try {
        YearMonth.from(Instant.parse(instant).atZone(BERLIN))
    } catch (_: DateTimeException) {
        null
    }
