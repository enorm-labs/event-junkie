package de.norm.events.scraper

import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.MonthDay

// The end of a party of several days, from the words a venue prints for it (ADR-029). An end given as a time alone is endOn's.

/** The longest party a title or a heading can state. A later end is a typo or last year's text, and would list the night for months. */
private const val MAX_PARTY_DAYS = 7L

/** A shorter length ends the next day at the latest, and the lists already keep that night. */
private const val MIN_LENGTH_HOURS = 25L

/** `35h`, `33 HR`, `66 Hours`. The digits follow no colon or dot, because `22:30h` is a clock. */
private val TITLE_LENGTH = Regex("""(?<![\d:.,])(\d{2,3})\s*(?:h|hrs?|hours?)\b""", RegexOption.IGNORE_CASE)

/**
 * The end of a party whose [title] prints its length (`NYE 35h`), counted from [start], or `null` without a start or a
 * length of more than a day. For the title only: in other text a number with an `h` is often a clock (`after 22h`).
 */
fun endAfterTitleLength(
    title: String,
    eventDate: LocalDate,
    start: LocalTime?
): LocalDateTime? {
    if (start == null) return null
    val hours =
        TITLE_LENGTH
            .findAll(title)
            .map { it.groupValues[1].toLong() }
            .firstOrNull { it in MIN_LENGTH_HOURS..Duration.ofDays(MAX_PARTY_DAYS).toHours() }
    return hours?.let(eventDate.atTime(start)::plusHours)
}

/** The date of a party's year-less [lastDay], or `null` when that day is not in the week after [eventDate]. */
fun lastDayOfParty(
    eventDate: LocalDate,
    lastDay: MonthDay
): LocalDate? = (1..MAX_PARTY_DAYS).map(eventDate::plusDays).firstOrNull { MonthDay.from(it) == lastDay }
