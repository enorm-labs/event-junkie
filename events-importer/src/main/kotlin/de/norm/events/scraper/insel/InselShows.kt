package de.norm.events.scraper.insel

import de.norm.events.scraper.DOORS_LABELS
import de.norm.events.scraper.FOUR_DIGIT_CLOCK
import de.norm.events.scraper.START_LABELS
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.labelledClock
import java.time.LocalTime

/**
 * This event once per show when its description [lines] bill several ([showBlocks]), each with its
 * own doors, start and sold-out flag (#6516); else this event alone. A block's `ausverkauft` marks
 * that show only; one outside every block, or in the title ([titleSoldOut]), marks them all. The
 * first show keeps the night's `sourceId`, so a stored row and its RSVPs stay; a later one appends
 * the `-HHmm` of its start, or of its doors when it bills no start. A later show that starts
 * before the first is past midnight, on the next day.
 */
internal fun ScrapedEvent.perShow(
    lines: List<String>,
    titleSoldOut: Boolean
): List<ScrapedEvent> {
    val shows = showBlocks(lines) ?: return listOf(this)
    val nightSoldOut = titleSoldOut || shows.outside.any { SOLD_OUT_LINE_PATTERN.containsMatchIn(it) }
    val first = shows.blocks.first().clock
    return shows.blocks.mapIndexed { index, show ->
        copy(
            eventDate = if (show.clock < first) eventDate.plusDays(1) else eventDate,
            doorsTime = show.doors,
            startTime = show.start,
            soldOut = nightSoldOut || show.soldOut,
            sourceId = if (index == 0) sourceId else "$sourceId-${show.clock.format(FOUR_DIGIT_CLOCK)}"
        )
    }
}

/** The header of one show of a night that bills several: `Konzert 1 (Tickets siehe unten!)`, `Show 2`. */
private val SHOW_HEADER = Regex("""^\W*(?:Konzert|Show)\s*\d+(?!\d)""", RegexOption.IGNORE_CASE)

/**
 * One show of a [ShowBlocks] night: its own times, whether its own lines call it sold out, and
 * the [clock] it is keyed and ordered by, its start or else its doors.
 */
private data class Show(
    val doors: LocalTime?,
    val start: LocalTime?,
    val soldOut: Boolean,
    val clock: LocalTime
)

/** The shows a description bills, and the lines outside every show's block. */
private class ShowBlocks(
    val blocks: List<Show>,
    val outside: List<String>
)

/**
 * The shows of a description with two or more [SHOW_HEADER] lines, each followed by its own
 * `Einlass` or `Beginn`. A block runs from its header to the next; the last one ends after the
 * time lines that follow it, so the prose below stays outside. Null when the description bills
 * fewer than two shows, a block has no time, or two blocks share a time, which would share a key.
 */
private fun showBlocks(lines: List<String>): ShowBlocks? {
    val headers = lines.indices.filter { SHOW_HEADER.containsMatchIn(lines[it]) }
    if (headers.size < 2) return null
    var lastEnd = headers.last() + 1
    while (lastEnd < lines.size && isClockLine(lines[lastEnd])) lastEnd++
    val ranges = headers.zip(headers.drop(1) + lastEnd) { from, to -> from until to }
    val shows =
        ranges.map { range ->
            val block = lines.slice(range)
            val doors = block.firstNotNullOfOrNull { labelledClock(it, DOORS_LABELS) }
            val start = block.firstNotNullOfOrNull { labelledClock(it, START_LABELS) }
            val clock = start ?: doors ?: return null
            Show(doors, start, block.any { SOLD_OUT_LINE_PATTERN.containsMatchIn(it) }, clock)
        }
    if (shows.map { it.clock }.toSet().size < shows.size) return null
    val inside = ranges.flatten().toSet()
    return ShowBlocks(shows, lines.filterIndexed { index, _ -> index !in inside })
}

/** A line that bills a doors or a start time. */
private fun isClockLine(line: String): Boolean = labelledClock(line, DOORS_LABELS) != null || labelledClock(line, START_LABELS) != null
