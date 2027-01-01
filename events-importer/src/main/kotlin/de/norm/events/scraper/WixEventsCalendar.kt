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
 * The endpoint refuses a request without [token], the anonymous visitor token the page gives to every reader. It is sent as
 * the `Authorization` header and is not logged, which is why this is not a data class. Wix caches the page with its token for
 * hours, and can refuse one that old (#7914); [tokenUrl] answers with a fresh one.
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

    /** Where the site of [pageUrl] gives a visitor the tokens of its apps ([wixEventsTokenOf]). Wix does not cache this answer. */
    fun tokenUrl(pageUrl: String): String = URI(pageUrl).resolve(TOKEN_ENDPOINT).toString()

    fun withToken(token: String): WixEventsCalendar = WixEventsCalendar(componentId, month, token)

    private companion object {
        const val MONTH_ENDPOINT = "/_api/wix-one-events-server/web/calendar-events/viewer"
        const val TOKEN_ENDPOINT = "/_api/v1/access-tokens"
    }
}

/** The calendar of [widget] ([WixEventsWarmupData.eventsWidget]), or null when it names no component or no token. */
internal fun wixCalendarOf(widget: JsonNode): WixEventsCalendar? {
    val componentId = widget.path("component").stringOrNull("id") ?: return null
    val month = widget.path("calendarLayout").stringOrNull("referenceDate")?.let(::berlinMonthOf)
    val token = widget.path("instance").stringOrNull("instance") ?: return null
    return WixEventsCalendar(componentId, month, token)
}

/** The Wix Events token in an answer of [WixEventsCalendar.tokenUrl], or null when it names none. */
internal fun wixEventsTokenOf(answer: JsonNode): String? = answer.path("apps").path(WixEventsWarmupData.WIX_EVENTS_APP_DEF_ID).stringOrNull("instance")

private fun berlinMonthOf(instant: String): YearMonth? =
    try {
        YearMonth.from(Instant.parse(instant).atZone(BERLIN))
    } catch (_: DateTimeException) {
        null
    }
