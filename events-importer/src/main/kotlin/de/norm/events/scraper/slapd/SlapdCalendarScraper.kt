package de.norm.events.scraper.slapd

import de.norm.events.event.EventType
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.H_MM_CLOCK
import de.norm.events.scraper.H_MM_FORMATTER
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.euroAmounts
import de.norm.events.scraper.hasFreeEntryPhrase
import de.norm.events.scraper.parseEnglishWeekdayAbbreviation
import de.norm.events.scraper.parseListing
import de.norm.events.scraper.parseTime
import de.norm.events.slug.SlugGenerator
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.time.LocalDate
import java.time.LocalTime
import java.time.Month

/**
 * Pure HTML parser for the month calendar in Slap'd's Canva Code embed.
 *
 * `div.cal` heads the month as `December <span>2026</span>`. Each day of `ol.cal-grid` is an
 * `li.cal-d` whose `b` holds the day and its weekday, with one `div.cal-ev` per event: `time`,
 * `strong` title, `span` text and an `em` price line. The weekday checks the day against the heading.
 * The time is prose (`Doors 18:30 · show 19:30`, `11:00 – 13:00`, `After the show`), and the price
 * line mixes the price with the series and a free part of the night (`Every Wednesday · workshop free`), which
 * are dropped: the import reads a lone "free" in the note as free entry. No event has a page of
 * its own, so each links the homepage and is keyed by date and title.
 *
 * Skipped without a warning: closed days, the private-hire placeholder and the Saturday run club.
 * The `p.cal-sh` happy hour beside an event and the weekly summary above the grid are not read.
 */
class SlapdCalendarScraper {
    private val logger = KotlinLogging.logger {}

    fun scrape(
        document: Document,
        pageUrl: String
    ): List<ScrapedEvent> {
        val calendar = document.selectFirst("div.cal") ?: return emptyList()
        val month = calendarMonth(calendar) ?: return emptyList<ScrapedEvent>().also { logger.warn { "Slap'd calendar has no month heading" } }
        val entries = calendar.select("ol.cal-grid > li.cal-d").flatMap { day -> day.select("> div.cal-ev").map { day to it } }
        return entries.parseListing(logger, "Slap'd calendar entry", url = pageUrl) { (day, entry) -> parseEntry(month, day, entry, pageUrl) }
    }

    private fun calendarMonth(calendar: Element): Pair<Month, Int>? {
        val heading = calendar.selectFirst("> h2") ?: return null
        val year = heading.selectFirst("span")?.text()?.toIntOrNull() ?: return null
        val month = Month.entries.firstOrNull { heading.ownText().trim().equals(it.name, ignoreCase = true) } ?: return null
        return month to year
    }

    private fun parseEntry(
        month: Pair<Month, Int>,
        day: Element,
        entry: Element,
        pageUrl: String
    ): ScrapedEvent? {
        val title =
            entry
                .selectFirst("> strong")
                ?.text()
                ?.trim()
                .orEmpty()
        if (title.isBlank() || NOT_AN_EVENT.containsMatchIn(title)) return null
        val dayNumber =
            day
                .selectFirst("> b")
                ?.ownText()
                ?.trim()
                ?.toIntOrNull() ?: error("Day without a number: $title")
        val date = LocalDate.of(month.second, month.first, dayNumber)
        val printedWeekday = parseEnglishWeekdayAbbreviation(day.selectFirst("> b > i")?.text())
        check(printedWeekday == null || printedWeekday == date.dayOfWeek) { "$title on $date is printed as $printedWeekday" }

        val description =
            entry
                .selectFirst("> span")
                ?.text()
                ?.trim()
                ?.ifBlank { null }
        val times = Times.of(entry.selectFirst("> time")?.text())
        val note = entry.selectFirst("> em")?.text()?.let(::priceLine)
        val amounts = euroAmounts(note)
        val doorPrice =
            DOOR_PRICE
                .find(note.orEmpty())
                ?.groupValues
                ?.get(1)
                ?.let { euroAmounts(it).firstOrNull() }

        return ScrapedEvent(
            title = title,
            description = description,
            eventType = eventType("$title $description").name,
            eventDate = date,
            doorsTime = times.doors,
            startTime = times.start,
            endTime = times.end,
            sourceUrl = pageUrl,
            sourceId = "${EventSource.SLAPD.sourceIdPrefix}$date-${SlugGenerator.slugify(title)}",
            pricePresale = amounts.firstOrNull { doorPrice == null || it.compareTo(doorPrice) != 0 },
            priceBoxOffice = doorPrice,
            priceNote = note?.takeUnless { PRICE_ONLY.matches(it) },
            free = hasFreeEntryPhrase(note)
        )
    }

    /** The price line without the series it names (`Every Saturday`) or a free workshop, or null when nothing else is left. */
    private fun priceLine(text: String): String? =
        text
            .split(SEGMENT)
            .map { it.trim() }
            .filterNot { it.isBlank() || SERIES.matches(it) || FREE_PART.matches(it) }
            .joinToString(" · ")
            .ifBlank { null }

    private fun eventType(text: String): EventType = TYPE_KEYWORDS.firstOrNull { (pattern, _) -> pattern.containsMatchIn(text) }?.second ?: EventType.OTHER

    /** The clocks in the `time` element: doors before `show`, else the first clock, and an end after a dash. */
    private data class Times(
        val doors: LocalTime?,
        val start: LocalTime?,
        val end: LocalTime?
    ) {
        companion object {
            fun of(text: String?): Times {
                val clocks = H_MM_CLOCK.findAll(text.orEmpty()).map { parseTime(it.value, H_MM_FORMATTER) }.toList()
                val doors = DOORS.find(text.orEmpty())?.let { parseTime(it.groupValues[1], H_MM_FORMATTER) }
                val start = if (doors != null) clocks.firstOrNull { it != doors } else clocks.firstOrNull()
                val end = RANGE.find(text.orEmpty())?.let { parseTime(it.groupValues[2], H_MM_FORMATTER) }
                return Times(doors, start, end)
            }
        }
    }

    private companion object {
        /** A closed day, the private-hire placeholder, and the Saturday run club and workout, which is sport. */
        val NOT_AN_EVENT = Regex("""^(?:closed\b|private (?:celebration|event|party|booking)|run club\b)""", RegexOption.IGNORE_CASE)
        val SEGMENT = Regex("""\s*·\s*""")
        val SERIES = Regex("""every \w+""", RegexOption.IGNORE_CASE)
        val FREE_PART = Regex("""(?:workshop|class)\s+free""", RegexOption.IGNORE_CASE)
        val PRICE_ONLY = Regex("""(?:tickets from\s+)?€\s*\d+(?:[.,]\d{1,2})?""", RegexOption.IGNORE_CASE)
        val DOOR_PRICE = Regex("""(€\s*\d+(?:[.,]\d{1,2})?)\s+(?:at the\s+)?door""", RegexOption.IGNORE_CASE)
        val DOORS = Regex("""doors\s+(\d{1,2}:\d{2})""", RegexOption.IGNORE_CASE)
        val RANGE = Regex("""(\d{1,2}:\d{2})\s*[–-]\s*(\d{1,2}:\d{2})""")

        /** First match wins: the dance nights name a style or a DJ, and a night that names none is [EventType.OTHER]. */
        val TYPE_KEYWORDS =
            listOf(
                Regex("""\b(?:poetry|spoken word|reading)\b""", RegexOption.IGNORE_CASE) to EventType.READING,
                Regex("""\b(?:murder mystery|whodunn?it)\b""", RegexOption.IGNORE_CASE) to EventType.SHOW,
                Regex("""\bquiz\b""", RegexOption.IGNORE_CASE) to EventType.QUIZ,
                Regex("""\b(?:comedy|stand-?up)\b""", RegexOption.IGNORE_CASE) to EventType.COMEDY,
                Regex(
                    """\b(?:dj|party|dance\w*|afro\w*|amapiano|dancehall|hip-hop|r&b|soul|salsa|konpa|bachata|reggaeton|soca)\b""",
                    RegexOption.IGNORE_CASE
                ) to EventType.PARTY,
                Regex("""\b(?:live|band|concert|drums)\b""", RegexOption.IGNORE_CASE) to EventType.CONCERT
            )
    }
}
