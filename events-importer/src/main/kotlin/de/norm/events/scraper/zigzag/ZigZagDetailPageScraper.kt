package de.norm.events.scraper.zigzag

import de.norm.events.common.stripMarkup
import de.norm.events.event.ArtistRole
import de.norm.events.scraper.DOORS_LABELS
import de.norm.events.scraper.SOLD_OUT_WORD
import de.norm.events.scraper.START_LABELS
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.descriptionText
import de.norm.events.scraper.euroAmounts
import de.norm.events.scraper.hasFreeEntryPhrase
import de.norm.events.scraper.labelledClock
import de.norm.events.scraper.splitBilingualDescription
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.math.BigDecimal
import java.time.LocalTime

/** What an event page adds to its listing row. */
data class ZigZagDetail(
    val description: String?,
    /** The second-language half of a blurb the page writes in both languages. */
    val descriptionAlt: String? = null,
    val startTime: LocalTime?,
    val doorsTime: LocalTime?,
    val price: BigDecimal?,
    /** The ticket block says that the entry is free. */
    val free: Boolean = false,
    val ticketUrl: String?,
    val elsewhere: Boolean,
    /** The location text names the Zig Zag Hall's address. */
    val atHall: Boolean = false,
    val artists: List<ScrapedArtist> = emptyList(),
    /** The night's shows when the page numbers two or more, each with its own clocks and status; else empty. */
    val shows: List<ZigZagShow> = emptyList()
)

/** One numbered show of a night: `2. Veranstaltung – Beginn: 20:30 Uhr – ausverkauft (Einlass ab 19:45 Uhr)`. */
data class ZigZagShow(
    val startTime: LocalTime,
    val doorsTime: LocalTime?,
    val soldOut: Boolean
)

/**
 * Pure parser for one Zig Zag event page, `/program-mai/<slug>`.
 *
 * The body is the line-up, the blurb, then a block opened by a "Tickets:" paragraph:
 * "Beginn: 20:00 Uhr (Einlass ab 19:00 Uhr)", "Eintritt: 25€", "Mitglieder: 12,50€" and a
 * "Location:" line. A night with free entry can leave the "Tickets:" paragraph out, and then the "Beginn:" paragraph opens the
 * block (event 20275). Times and prices are read from that block only, so a blurb's "show" or "€" is
 * never one. The JSON-LD `startDate` is the doors time, so it is not read. A two-show night numbers
 * its shows, one paragraph each: `1. Veranstaltung – Beginn: 18:00 Uhr (Einlass ab 17:00 Uhr)`, then
 * `2. Veranstaltung – Beginn: 20:30 Uhr – ausverkauft (…)`. [ZigZagDetail.shows] reads them, and a
 * show is sold out only when its own line says so: the block's `sofern nicht ausverkauft` is no
 * status (#7255). A hall page names its location in an image, or in a heading after the
 * "location:" line (`Gasometer Schöneberg, Torgauer Strasse 12-15`), so
 * [ZigZagDetail.elsewhere] means something on a club page only, and [ZigZagDetail.atHall] reads the
 * headings too.
 *
 * The line-up comes before the "(for English please scroll down)" line, one musician a line:
 * `Name - instrument (country)` in `h3` or `p` elements, or in one `h3` broken by `<br>`. The dash
 * can be an en dash or lack the space before it, and the country can be missing or lack its opening
 * bracket, or name two countries (`(DE/IE)`). A `Special Guest: Name (instrument)` line joins them. Each name is a headliner, because a band has no
 * support act; the instrument has no field to go to.
 *
 * The blurb's paragraphs are a blank line apart, and a run of line-up lines stays one paragraph.
 * The blurb keeps its bold and italic (#6023): the venue bolds each band and musician where the blurb introduces them.
 * The pointer line is then `_(for English please scroll down)_`, which the split still finds, and the fallback drops
 * it by its plain copy, [stripMarkup] of the line.
 */
class ZigZagDetailPageScraper {
    fun scrape(document: Document): ZigZagDetail {
        val paragraphs = document.select(".eventitem-column-content p")
        val ticketsAt =
            paragraphs.indexOfFirst { TICKETS_HEADING.matches(it.text().trim()) }.takeIf { it >= 0 }
                ?: paragraphs.indexOfFirst { START_LINE.containsMatchIn(it.text().trim()) }
        val blurb = if (ticketsAt >= 0) paragraphs.take(ticketsAt) else paragraphs.toList()
        val tickets = if (ticketsAt >= 0) paragraphs.drop(ticketsAt).joinToString(" ") { it.text() } else ""
        val lines = blurb.mapNotNull(::blurbLine)
        // The pointer line stays in until the split, which needs it to know the text holds both languages.
        val bilingual = splitBilingualDescription(paragraphs(lines))
        return ZigZagDetail(
            description = bilingual?.original ?: paragraphs(lines.filterNot { ENGLISH_BELOW.matches(stripMarkup(it)) }).ifEmpty { null },
            descriptionAlt = bilingual?.alt,
            startTime = labelledClock(tickets, START_LABELS),
            doorsTime = labelledClock(tickets, DOORS_LABELS),
            price = ADMISSION.find(tickets)?.let { euroAmounts(it.value).firstOrNull() },
            free = hasFreeEntryPhrase(tickets),
            ticketUrl = document.selectFirst(".eventitem-column-content a[href*=eventim]")?.absUrl("href")?.ifEmpty { null },
            atHall = LOCATION.find(ticketsWithHeadings(document))?.let { HALL_ADDRESS.containsMatchIn(it.value) } ?: false,
            elsewhere = LOCATION.find(tickets)?.let { HOME_ADDRESS !in it.value.lowercase() } ?: false,
            artists = lineup(document),
            shows = shows(if (ticketsAt >= 0) paragraphs.drop(ticketsAt).map { it.text().trim() } else emptyList())
        )
    }

    /** The numbered shows, or none when fewer than two have a start or two share one, which would share a key. */
    private fun shows(ticketLines: List<String>): List<ZigZagShow> {
        val shows =
            ticketLines.filter { SHOW_LINE.containsMatchIn(it) }.map { line ->
                val start = labelledClock(line, START_LABELS) ?: return emptyList()
                ZigZagShow(start, labelledClock(line, DOORS_LABELS), SOLD_OUT.containsMatchIn(line))
            }
        return shows.takeIf { it.size >= 2 && it.distinctBy(ZigZagShow::startTime).size == it.size }.orEmpty()
    }

    private fun ticketsWithHeadings(document: Document): String =
        document
            .select(".eventitem-column-content")
            .select("p, h1, h2, h3, h4")
            .dropWhile { !TICKETS_HEADING.matches(it.text().trim()) }
            .joinToString(" ") { it.text() }

    private fun lineup(document: Document): List<ScrapedArtist> =
        document
            .select(".eventitem-column-content h3, .eventitem-column-content p")
            .takeWhile { it.text().trim().let { text -> !ENGLISH_BELOW.matches(text) && !TICKETS_HEADING.matches(text) } }
            .flatMap { it.lines() }
            .mapNotNull {
                (LINEUP_LINE.matchEntire(it) ?: GUEST_LINE.matchEntire(it))
                    ?.groupValues
                    ?.get(1)
                    ?.trim()
            }.filter { it.split(' ').size <= MAX_NAME_WORDS }
            .distinct()
            .map { ScrapedArtist(name = it, role = ArtistRole.HEADLINER) }

    /** The `<br>`-separated lines, a `<br>` inside `<strong>` included. */
    private fun Element.lines(): List<String> =
        clone()
            .apply { select("br").after("\n") }
            .wholeText()
            .lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() }

    /** The blurb's paragraphs a blank line apart, a run of line-up lines kept together as one. */
    private fun paragraphs(lines: List<String>): String =
        lines.zipWithNext().fold(lines.firstOrNull().orEmpty()) { text, (previous, line) ->
            text + (if (isLineupLine(previous) && isLineupLine(line)) "\n" else "\n\n") + line
        }

    private fun isLineupLine(line: String): Boolean = LINEUP_LINE.matches(stripMarkup(line))

    /** One paragraph of the blurb with its bold and italic, on one line as the split reads it. */
    private fun blurbLine(paragraph: Element): String? = paragraph.descriptionText(keepMarkup = true)?.replace(LINE_BREAKS, " ")

    private companion object {
        const val HOME_ADDRESS = "hauptstr"

        /** The marks the hall's address prints: the building, its street and its campus. */
        val HALL_ADDRESS = Regex("""gasometer|torgauer\s+str|\beuref\b""", RegexOption.IGNORE_CASE)

        val TICKETS_HEADING = Regex("""tickets\s*:""", RegexOption.IGNORE_CASE)

        /** A numbered show's paragraph: `1. Veranstaltung – Beginn: 18:00 Uhr`. */
        val SHOW_LINE = Regex("""^\d+\.\s*veranstaltung\b""", RegexOption.IGNORE_CASE)
        val SOLD_OUT = Regex(SOLD_OUT_WORD, RegexOption.IGNORE_CASE)

        /** `Beginn: 20:00 Uhr (Einlass ab 19:00 Uhr)`, the first line of a block without its heading. */
        val START_LINE = Regex("""^beginn\s*:\s*\d""", RegexOption.IGNORE_CASE)
        val LINE_BREAKS = Regex("""\s*\n\s*""")
        val ENGLISH_BELOW = Regex("""\(for english please scroll down\)""", RegexOption.IGNORE_CASE)

        /** The full admission, which the members' rate after it never precedes. */
        val ADMISSION = Regex("""eintritt\s*:?\s*\d+(?:,\d{2})?\s*€""", RegexOption.IGNORE_CASE)
        val LOCATION = Regex("""location[^:]*:.{0,120}""", RegexOption.IGNORE_CASE)

        /**
         * `Mette Nadja Hansen - Vocals (DK)`, `JOHANN GIESECKE- Trombone`, `Kelvin Sholar - piano USA)`, `Jeff Aug - Guitar (USA/DE)`;
         * a comma in the name or a full stop means a blurb line.
         */
        val LINEUP_LINE = Regex("""(\p{L}[^,.!?:;()]{1,60}?)\s*[-–]\s+\p{L}[^.!?:;()]{0,40}?(?:\s*\(?\p{L}{2,3}(?:\s*/\s*\p{L}{2,3})*\))?""")

        /** `Special Guest: MFA Kera (vocals)`, the last line of event 13835's band. */
        val GUEST_LINE = Regex("""special guests?\s*:\s*(\p{L}[^,.!?:;()]{1,60}?)(?:\s*\([^()]*\))?""", RegexOption.IGNORE_CASE)
        const val MAX_NAME_WORDS = 5
    }
}
