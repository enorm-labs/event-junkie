package de.norm.events.scraper

import org.jsoup.nodes.Document
import java.time.LocalDate
import java.time.LocalTime

/** The shop's event number, the last path segment: `…-am-3-10-2026/e2535642`. */
val RESERVIX_EVENT_ID = Regex("""/e(\d+)$""")

/**
 * The cards of a venue's page on `www.reservix.de`, `/<city>/venue/<slug>/v<id>`, 8 to a page, the next at `/v<id>/2`.
 * Both a venue's white-label shop and `www.reservix.de` disallow `/events` in `robots.txt`; the venue page and the event
 * pages are allowed (#5496). A card's `time` lines carry the date (`Di., 15. Dez. 2026`) and the start (`19:30 Uhr`).
 */
const val RESERVIX_VENUE_CARDS = ".p-venue__event-list a[data-sync-id]"

/** The date of a card's `time` lines; the long month forms `Juni`, `Juli` and `Sept.` share their first three letters with the abbreviation. */
fun reservixCardDate(times: String): LocalDate? {
    val (day, month, year) = CARD_DATE.find(times)?.destructured ?: return null
    val monthOfYear = parseGermanMonthAbbreviation(month.take(MONTH_LETTERS)) ?: return null
    return runCatching { LocalDate.of(year.toInt(), monthOfYear, day.toInt()) }.getOrNull()
}

/** The first clock of a card's `time` lines: `19:00 - 22:00 Uhr` starts at 19:00. */
fun reservixCardClock(times: String): LocalTime? = CARD_CLOCK.find(times)?.let { LocalTime.of(it.groupValues[1].toInt(), it.groupValues[2].toInt()) }

/** The next venue page. The last page still links a next one, disabled, which serves the last page again. */
fun Document.nextReservixVenuePage(url: String): String? {
    val page =
        PAGE_NUMBER
            .find(url)
            ?.groupValues
            ?.get(1)
            ?.toInt() ?: 1
    return nextPageUrl(".button-navigation-icon:not(.button--disabled)[href$=/${page + 1}]")
}

private val CARD_DATE = Regex("""(\d{1,2})\.\s*(\p{L}+)\.?\s+(\d{4})""")
private val CARD_CLOCK = Regex("""\b([01]?\d|2[0-3]):([0-5]\d)\b""")
private const val MONTH_LETTERS = 3

/** The page after the venue's number: `/berlin/venue/art-stalker/v41370/2`; the first page has none. */
private val PAGE_NUMBER = Regex("""/v\d+/(\d+)$""")
