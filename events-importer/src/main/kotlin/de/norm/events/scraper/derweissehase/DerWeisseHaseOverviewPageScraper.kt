package de.norm.events.scraper.derweissehase

import de.norm.events.event.ArtistRole
import de.norm.events.event.EventType
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.LINE_UP_WORD
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.WHITESPACE
import de.norm.events.scraper.attrAt
import de.norm.events.scraper.cleanEventTitle
import de.norm.events.scraper.dateCheckedAgainstWeekday
import de.norm.events.scraper.dateTitleId
import de.norm.events.scraper.derweissehase.DerWeisseHaseOverviewPageScraper.Companion.LINEUP_SEPARATOR
import de.norm.events.scraper.derweissehase.DerWeisseHaseOverviewPageScraper.Companion.LINE_UP_HEADING
import de.norm.events.scraper.derweissehase.DerWeisseHaseOverviewPageScraper.Companion.ORIGIN_TAG
import de.norm.events.scraper.derweissehase.DerWeisseHaseOverviewPageScraper.Companion.RA_EVENT_URL
import de.norm.events.scraper.derweissehase.DerWeisseHaseOverviewPageScraper.Companion.UNANNOUNCED_SLOT_PATTERN
import de.norm.events.scraper.isNonArtistName
import de.norm.events.scraper.parseGermanDate
import de.norm.events.scraper.parseGermanWeekday
import de.norm.events.scraper.parseListing
import de.norm.events.scraper.parseTime
import de.norm.events.scraper.resolveUrl
import de.norm.events.scraper.textAt
import de.norm.events.scraper.textLines
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.time.LocalDate
import java.time.LocalTime

/**
 * Pure HTML parser for Der Weiße Hase's Contao event listing.
 *
 * Every upcoming night is one `.event50` block wrapping a single `a.eventlistlink` — the club
 * sells through RA and has no per-event page, so the anchor points off-site and the night
 * renders inline:
 *
 * ```
 * <p class="dater">Donnerstag 06.08.2026 23:00</p>   ← weekday, dotted date, start time
 * <h1>straff / thursday techno</h1>                   ← the night's name
 * <p class="text">                                    ← optional note, then the roster
 * <p>free entry until midnight*</p>
 * <h4>LINE UP</h4>
 * <p>Fran-Cee, Fabian Fischbach, DAV3 + Surprise DJ</p>
 * ```
 *
 * **`p.text` is not a usable container.** The CMS nests `<h4>` and `<p>` inside a `<p>`, which
 * no HTML parser accepts: Jsoup closes `p.text` at the first `<h4>`, leaving it empty and
 * hoisting note, heading and roster to siblings of `h1` inside `.eventrahm`. This parser walks
 * `.eventrahm`'s children as one ordered stream keyed off content — the roster is every element
 * after the [LINE_UP_HEADING] up to the next heading, and everything between the title and it is
 * the note. Most nights put the whole roster in one `<p>`, but some write one `<p>` per act.
 *
 * The roster splits on commas, `+` and `<br>` only, never `&` ([LINEUP_SEPARATOR]): the club
 * writes back-to-back billings as separate entries but uses `&` *inside* act names ("Drauf &
 * Dran DJ Team"). An unbooked slot ("+ Residents") is dropped on a fully anchored match
 * ([UNANNOUNCED_SLOT_PATTERN]), so a real act is never caught, and only a Resident Advisor
 * *event* link becomes the ticket URL ([RA_EVENT_URL]) — a night whose RA page is not up links
 * to the club's profile or a bare `#`. A note line about entry ([ENTRY_NOTE]) is the
 * `priceNote` and any other note line the description. The club prints no unconditional figure, and
 * its entry lines are conditional ("free entry until midnight*", "5€ until 1 AM ( with Ticket )"), so
 * neither becomes a price or a free night. Every act is a `DJ`, the club billing no headliner.
 *
 * @see DER_WEISSE_HASE_LIMITATIONS for what the club does not publish.
 * @see DerWeisseHaseWebsiteImporter for the HTTP fetch orchestrator.
 */
@Suppress("LongComment") // 8 of these lines are the malformed markup the ordered-stream walk exists to survive.
class DerWeisseHaseOverviewPageScraper {
    private val logger = KotlinLogging.logger {}

    /**
     * Parses all announced nights from the event listing, in listing order.
     *
     * @param baseUrl the URL the document was fetched from, stored as each event's
     * [ScrapedEvent.sourceUrl] — no per-event page.
     */
    fun scrape(
        document: Document,
        baseUrl: String
    ): List<ScrapedEvent> {
        val blocks = document.select("div.event50:has(.eventrahm)")
        return blocks.parseListing(logger, "Der Weiße Hase event block") { block ->
            parseBlock(block, baseUrl)
        }
    }

    /** Parses one `.event50` block into a [ScrapedEvent], or `null` without a title or usable date. */
    private fun parseBlock(
        block: Element,
        baseUrl: String
    ): ScrapedEvent? {
        val content = block.selectFirst(".eventrahm") ?: return null
        val cleanedTitle = content.textAt("h1")?.let(::cleanEventTitle)
        val title = cleanedTitle?.text
        if (title.isNullOrBlank()) {
            logger.warn { "No title in Der Weiße Hase event block, skipping" }
            return null
        }

        val dateLine = content.textAt("p.dater").orEmpty()
        val eventDate = parseDateLine(dateLine)
        if (eventDate == null) {
            logger.warn { "Unparseable Der Weiße Hase date line '$dateLine' for '$title', skipping" }
            return null
        }

        val lineupHeading = content.children().firstOrNull { isLineUpHeading(it) }
        val (entryLines, otherLines) = noteBefore(content, lineupHeading).partition { ENTRY_NOTE.containsMatchIn(it) }
        return ScrapedEvent(
            title = title,
            soldOut = cleanedTitle.soldOut,
            description = otherLines.joinToString("\n").ifBlank { null },
            priceNote = entryLines.joinToString("\n").ifBlank { null },
            // The club programmes nothing but DJ nights and states no category, so the type is fixed, not
            // inferred from the night's name.
            eventType = EventType.PARTY.name,
            // The club names no style but programmes techno, so the venue is the default.
            eventDate = eventDate,
            startTime = parseStartTime(dateLine),
            // The flyer is served from a root-relative path, so it needs resolving against the listing URL.
            imageUrl = block.attrAt(".stpic img", "src")?.let { runCatching { resolveUrl(baseUrl, it) }.getOrNull() },
            // No per-event page, so every night points at the listing and takes its identity from date
            // plus slugified title. Both are needed: a recurring night reuses its title across weeks, and
            // two nights can share one date (a daytime rave and its evening aftershow).
            sourceUrl = baseUrl,
            sourceId = EventSource.DER_WEISSE_HASE.dateTitleId(eventDate, title),
            ticketUrl = block.selectFirst("a.eventlistlink")?.absUrl("href")?.takeIf { RA_EVENT_URL.matches(it) },
            artists = parseLineup(rosterAfter(lineupHeading))
        )
    }

    /** The date part of a `"Donnerstag 06.08.2026 23:00"` line, checked against its weekday ([dateCheckedAgainstWeekday]). */
    private fun parseDateLine(dateLine: String): LocalDate? {
        val groups = DATE_LINE_PATTERN.find(dateLine)?.groupValues ?: return null
        return parseGermanDate(groups[DATE_GROUP])?.let { dateCheckedAgainstWeekday(it, parseGermanWeekday(groups[WEEKDAY_GROUP]), dateLine) }
    }

    /** The time part of a `"Donnerstag 06.08.2026 23:00"` line — when the doors open and the night starts. */
    private fun parseStartTime(dateLine: String): LocalTime? = parseTime(DATE_LINE_PATTERN.find(dateLine)?.groupValues?.get(TIME_GROUP))

    /** True when [element] is the [LINE_UP_HEADING] that introduces the roster. */
    private fun isLineUpHeading(element: Element): Boolean = LINE_UP_HEADING.matches(element.text().trim())

    /**
     * The night's note — the club's lines between the title and the roster heading. Written as a `<p>` ("free entry until midnight*") or another `<h4>`
     * ("Women & FLINTA free until 1 AM"), so taken by position rather than tag. The `&nbsp;` spacer
     * paragraph the CMS emits after every title reads as blank and is dropped.
     */
    private fun noteBefore(
        content: Element,
        lineupHeading: Element?
    ): List<String> {
        val children = content.children()
        val start = children.indexOfFirst { it.tagName() == "h1" }
        val end = lineupHeading?.let { children.indexOf(it) } ?: children.size
        if (start < 0 || end <= start) return emptyList()
        return children
            .subList(start + 1, end)
            .map { it.text().trim() }
            .filter { it.isNotBlank() }
    }

    /**
     * The roster elements: every sibling after [lineupHeading] up to the next heading or the end of
     * `.eventrahm`. One `<p>` on most nights, one `<p>` per act on some (#4030).
     */
    private fun rosterAfter(lineupHeading: Element?): List<Element> =
        generateSequence(lineupHeading?.nextElementSibling()) { it.nextElementSibling() }
            .takeWhile { !HEADING_TAG.matches(it.tagName()) }
            .toList()

    /**
     * The DJs billed for the night, in listing order: the lines of the [roster] elements, whose names
     * are separated by `<br>` or [LINEUP_SEPARATOR] punctuation. An [ORIGIN_TAG] goes first, because it
     * can sit inside a pair (`Andy Panthen LOPEZ (PT) & Shanai`, #6850). The `&nbsp;` spacers read as blank
     * and drop out. Placeholders ([isNonArtistName]) and unbooked slots ([UNANNOUNCED_SLOT_PATTERN])
     * are dropped rather than minted, and an act listed twice is billed once.
     */
    private fun parseLineup(roster: List<Element>): List<ScrapedArtist> =
        roster
            .flatMap { it.textLines() }
            .map { it.replace(ORIGIN_TAG, "") }
            .flatMap { it.split(LINEUP_SEPARATOR) }
            .map { it.trim() }
            .filter { it.isNotBlank() && !isNonArtistName(it) && !isUnannouncedSlot(it) }
            .distinctBy { it.lowercase() }
            .map { ScrapedArtist(name = it, role = ArtistRole.DJ) }

    /** True when [name] is an unbooked billing slot rather than a performer — see [UNANNOUNCED_SLOT_PATTERN]. */
    private fun isUnannouncedSlot(name: String): Boolean = UNANNOUNCED_SLOT_PATTERN.matches(name.trim().replace(WHITESPACE, " "))

    private companion object {
        /**
         * A date line — `"Donnerstag 06.08.2026 23:00"` — capturing the weekday, the dotted date and
         * the time. Anchored at the weekday so a line merely mentioning a date in prose cannot be
         * read as one.
         */
        private val DATE_LINE_PATTERN = Regex("""^\s*(\p{L}+)\s+(\d{1,2}\.\d{1,2}\.\d{4})(?:\s+(\d{1,2}:\d{2}))?""")
        private const val WEEKDAY_GROUP = 1
        private const val DATE_GROUP = 2
        private const val TIME_GROUP = 3

        /** A heading tag, which ends the roster: a note after it is never an act. */
        private val HEADING_TAG = Regex("h[1-6]")

        /**
         * The heading the club puts above a roster: `LINE UP` on most nights, `Musikanten:` on some. Matched whole and
         * case-insensitively, so a note written as an `<h4>` never opens the roster.
         */
        private val LINE_UP_HEADING = Regex("""(?:$LINE_UP_WORD|musikanten):?""", RegexOption.IGNORE_CASE)

        /**
         * A note line about entry: "free entry until midnight*", "Women & FLINTA free until 1 AM",
         * "Geburtstagskinder … erhalten freien Eintritt!", or a euro figure, "5€ until 1 AM ( with Ticket )".
         */
        private val ENTRY_NOTE =
            Regex("""\b(?:free|frei\w*|eintritt|entry|admission)\b|\d+(?:[.,]\d+)?\s*€|€\s*\d""", RegexOption.IGNORE_CASE)

        /**
         * Separators inside a roster line: comma, `+` and a dash with a space on each side (`Tragik - DefJam - Kenny`).
         * Deliberately **not** `&` — act names contain one ("Drauf & Dran DJ Team") — and not `/`, never used to separate
         * two DJs. A number tag glued to the next name (`Emma (8)Youston`) also ends an act: the club's markup puts no
         * space between two names there.
         */
        private val LINEUP_SEPARATOR = Regex("""\s*[,+]\s*|\s+[-–]\s+|(?<=\(\d{1,2}\))(?=\S)""")

        /**
         * A country tag in capitals after an act (`JUICY (DE)`, `LOPEZ (PT)`), at the end of the entry or before the next
         * name. The shared cleanup strips only a trailing one, so it misses a tag in the middle of an `&` pair.
         */
        private val ORIGIN_TAG = Regex("""\s*\(\s*[A-Z]{2,3}(?:\s*[/,+&-]\s*[A-Z]{2,3})*\s*\)(?=\s|[,+]|$)""")

        /**
         * An unbooked billing slot printed in place of a name: the residents ("Residents", "Resident
         * DJs"), an unannounced guest ("Surprise DJ", "surprise Act") or an undecided DJ-contest slot
         * ("Contest Winner"). Anchored, so a real act merely containing one of these words — the band
         * The Residents included — is untouched.
         */
        private val UNANNOUNCED_SLOT_PATTERN =
            Regex("""residents?(?:\s+djs?)?|surprise\s+(?:dj|act|guest)s?|contest\s+winners?""", RegexOption.IGNORE_CASE)

        /**
         * A Resident Advisor **event** page. Every night's tickets link there; a night whose RA page
         * is not published yet links to the club's RA profile (`ra.co/clubs/…`) or a bare `#` on the
         * listing, neither a ticket URL.
         */
        private val RA_EVENT_URL = Regex("""https?://(?:[\w-]+\.)?ra\.co/events/\d+/?""", RegexOption.IGNORE_CASE)
    }
}
