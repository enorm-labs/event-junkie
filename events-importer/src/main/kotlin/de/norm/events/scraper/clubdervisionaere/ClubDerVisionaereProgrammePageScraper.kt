package de.norm.events.scraper.clubdervisionaere

import de.norm.events.common.BERLIN
import de.norm.events.event.ArtistRole
import de.norm.events.event.EventType
import de.norm.events.scraper.NIGHT_ENDS
import de.norm.events.scraper.RunningOrderClock
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.SlotPart
import de.norm.events.scraper.b2bParts
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.cleanEventTitle
import de.norm.events.scraper.clubdervisionaere.ClubDerVisionaereProgrammePageScraper.Companion.FLOOR_LABEL_PATTERN
import de.norm.events.scraper.firstUnpaired
import de.norm.events.scraper.inferYearForWeekday
import de.norm.events.scraper.isNonArtistName
import de.norm.events.scraper.lastDayOfParty
import de.norm.events.scraper.mapSkippingFailures
import de.norm.events.scraper.mapText
import de.norm.events.scraper.parseClock
import de.norm.events.scraper.parseEnglishMonthAbbreviation
import de.norm.events.scraper.parseGermanWeekdayAbbreviation
import de.norm.events.scraper.parseTime
import de.norm.events.scraper.splitSegmentOnConjunctions
import de.norm.events.scraper.stripArtistSuffix
import de.norm.events.scraper.stripLineupBracket
import de.norm.events.slug.SlugGenerator
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.time.Clock
import java.time.DateTimeException
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.MonthDay

/**
 * Pure HTML parser for the Club der Visionäre programme page, shared by all three rooms it
 * lists (see [ClubDerVisionaereRoom]).
 *
 * One chronological run of `div[id^=post-]` blocks in `div#programmC`, each with a
 * `div.headerTxt` date cell, a `p.headerTxt.<room>` title whose colour class names the room, and
 * a sequence of `<p>` lineup lines. [scrape] walks **every** block — the date carry-forward spans
 * rooms — but returns only the requested room's.
 *
 * Four quirks:
 *
 * 1. **Year-less dates.** The cell reads `Fr. 31.7.`, sometimes without the dot after the
 * weekday; the German weekday disambiguates the year via [inferYearForWeekday].
 * 2. **Dates print once per day.** A night sharing its date with the block above — a boat
 * party and the club afterparty after it — has an *empty* cell and inherits the preceding
 * block's date. A dateless block with nothing before it is skipped, not guessed.
 * 3. **The lineup is prose.** Acts are `// <name>` paragraphs, optionally under a `<label>:`
 * paragraph — a floor (`Main:`, `Chill Floor:`) or a billing section (`Live Band featuring:`,
 * `DJ Sets:`). A trailing `LIVE` marker or `from HH:mm` set time may ride on the act line; the
 * set time is that act's set start (#2002), with no end. The night's start is not printed here —
 * the homepage prints it, and the importer joins it on (see [ClubDerVisionaereHomePageScraper]).
 * 4. **Lineups pasted from Resident Advisor** sit in `<div>`/`<span>` wrappers below the content
 * box (#6439). A block owns every match inside it that no nested block owns, and is found at any depth, once per post id.
 *
 * Parenthesised names stay whole — `Los Refrescos (Dandy Jack & Argenis Brito)` is one act
 * billed with its members, `Naima (2)` a Resident Advisor disambiguator.
 *
 * @see CLUB_DER_VISIONAERE_LIMITATIONS for what the venue does not publish.
 * @see ClubDerVisionaereWebsiteImporter and its sibling room importers for the fetch orchestration.
 */
class ClubDerVisionaereProgrammePageScraper(
    /** Clock for weekday-based year inference; override in tests. */
    private val clock: Clock = Clock.system(BERLIN)
) {
    private val logger = KotlinLogging.logger {}

    /**
     * Parses the programme page, returning only the events of the given [room].
     *
     * @param sourceUrl the URL the document was fetched from; no per-event URLs exist, so it is
     * every event's `sourceUrl`.
     * @param room the room whose nights to return.
     */
    fun scrape(
        document: Document,
        sourceUrl: String,
        room: ClubDerVisionaereRoom
    ): List<ScrapedEvent> {
        val blocks = document.select(EVENT_BLOCK_SELECTOR).distinctBy { it.id() }
        logger.info { "Found ${blocks.size} programme block(s) on the Club der Visionäre page" }

        val events =
            withCarriedDates(blocks)
                .filter { (block, _) -> roomOf(block) == room }
                .mapSkippingFailures(logger, { (block, _) -> "Club der Visionäre block ${block.id()}" }) { (block, date) ->
                    parseBlock(block, date, sourceUrl, room)
                }

        logger.info { "Parsed ${events.size} event(s) for ${room.eventSource.name}" }
        return events
    }

    /**
     * Pairs each block with its date, carrying the last seen date into blocks with an empty cell
     * (quirk 2). Runs over all rooms because a night can inherit from another room's block.
     */
    private fun withCarriedDates(blocks: List<Element>): List<Pair<Element, LocalDate?>> {
        var lastDate: LocalDate? = null
        return blocks.map { block ->
            lastDate = parseDate(block) ?: lastDate
            block to lastDate
        }
    }

    /** The room from the title's colour class; null when the title is missing or unknown. */
    private fun roomOf(block: Element): ClubDerVisionaereRoom? {
        val title = block.ownMatches(TITLE_SELECTOR).firstOrNull() ?: return null
        return ClubDerVisionaereRoom.entries.firstOrNull { title.hasClass(it.titleClass) }
    }

    private fun parseBlock(
        block: Element,
        eventDate: LocalDate?,
        sourceUrl: String,
        room: ClubDerVisionaereRoom
    ): ScrapedEvent? {
        val cleanedTitle =
            block.ownText(TITLE_SELECTOR)?.let(::cleanEventTitle) ?: run {
                logger.warn { "Club der Visionäre block ${block.id()} has no title, skipping" }
                return null
            }
        val title = cleanedTitle.text

        val postId = block.id().removePrefix(POST_ID_PREFIX).takeIf { it.isNotBlank() && it != block.id() }
        if (postId == null) {
            logger.warn { "Club der Visionäre block for '$title' has no post id, skipping" }
            return null
        }

        if (eventDate == null) {
            logger.warn { "No date available for Club der Visionäre event '$title' (no preceding dated block), skipping" }
            return null
        }

        val end = endInTitle(title, eventDate)

        return ScrapedEvent(
            title = title,
            soldOut = cleanedTitle.soldOut,
            // Every listing is a club night; the venue publishes no category.
            eventType = EventType.PARTY.name,
            genre = room.genreFor(title),
            eventDate = eventDate,
            // No per-event pages: the programme page is every night's source.
            sourceUrl = sourceUrl,
            sourceId = "${room.eventSource.sourceIdPrefix}$postId",
            startTime = earliestSlotTime(block),
            endDate = end?.toLocalDate(),
            endTime = end?.toLocalTime(),
            artists = parseLineup(block, eventDate)
        )
    }

    /**
     * The earliest slot time the block's act lines carry (`// The Omniversal Earkestra LIVE from
     * 21:00`, `// Guest DJs from 23:00` → 21:00), or `null` when none does.
     *
     * A slot time is when one act plays, not when the night opens, which is why [parseActLine]
     * strips it from the name. The earliest of them is still the best evidence the listing gives
     * that the night is open, and a Sonnenraum Monday carries nothing else (#1687). The homepage's
     * NEXT box outranks it wherever it has an answer.
     */
    private fun earliestSlotTime(block: Element): LocalTime? =
        block
            .ownMatches(LINEUP_LINE_SELECTOR)
            .mapNotNull { SET_TIME_TAIL_PATTERN.find(it.text().replace(NON_BREAKING_SPACE, ' ').trim())?.groupValues?.get(1) }
            .mapNotNull(::parseTime)
            .minOrNull()

    /**
     * The block's German `Wd. D.M.` date cell, year from the weekday. `null` for an empty cell
     * (the shared-date case) or an unparseable one.
     */
    private fun parseDate(block: Element): LocalDate? {
        val dateText = block.ownText(DATE_SELECTOR) ?: return null
        val match = DATE_PATTERN.find(dateText) ?: return null
        val (weekdayText, day, month) = match.destructured
        val monthDay =
            try {
                MonthDay.of(month.toInt(), day.toInt())
            } catch (_: DateTimeException) {
                return null
            }
        return inferYearForWeekday(monthDay, parseGermanWeekdayAbbreviation(weekdayText), clock)
    }

    /**
     * The block's `// <act>` lines as artists, tracking floor and billing section.
     *
     * A `<label>:` paragraph opens a section: a floor label ([FLOOR_LABEL_PATTERN]) becomes the
     * [stage][ScrapedArtist.stage] of the acts below, a live-band section bills them as headliners,
     * anything else resets both so a section naming neither cannot leak a stage onto later acts.
     *
     * De-duplicated by name: an act billed twice on one night (a live-band member who also plays
     * a DJ set later, e.g. Remain In Love) would produce two `event_artist` rows for one pair and
     * violate the unique constraint. First billing wins — its lineup position and role.
     */
    private fun parseLineup(
        block: Element,
        eventDate: LocalDate
    ): List<ScrapedArtist> {
        var stage: String? = null
        var sectionIsLive = false
        val artists = mutableListOf<ScrapedArtist>()

        for (paragraph in block.ownMatches(LINEUP_LINE_SELECTOR)) {
            val line = paragraph.text().replace(NON_BREAKING_SPACE, ' ').trim()
            when {
                line.isBlank() -> {
                    continue
                }

                !line.startsWith(ACT_MARKER) -> {
                    val label = line.removeSuffix(":").trim()
                    stage = label.takeIf { FLOOR_LABEL_PATTERN.containsMatchIn(it) }
                    sectionIsLive = LIVE_MARKER_PATTERN.containsMatchIn(label)
                }

                else -> {
                    artists += parseActLine(line, stage, sectionIsLive, eventDate)
                }
            }
        }
        return artists.distinctBy { SlugGenerator.slugify(it.name) }
    }

    /**
     * One `// <act>` line into artist entries — usually one, two for a co-bill or `b2b` slot.
     *
     * An act marked `LIVE` (or under a live-band section) is [LIVE][de.norm.events.event.ArtistRole.LIVE]
     * rather than [DJ][de.norm.events.event.ArtistRole.DJ]: the venue's own statement that the act
     * performs. Everything else here is a DJ set. A
     * `from HH:mm` tail is the set's start; one before [NIGHT_ENDS] is already the next day.
     */
    private fun parseActLine(
        line: String,
        stage: String?,
        sectionIsLive: Boolean,
        eventDate: LocalDate
    ): List<ScrapedArtist> {
        val setStart =
            SET_TIME_TAIL_PATTERN.find(line)?.let { parseTime(it.groupValues[1].padStart(CLOCK_LENGTH, '0')) }?.let { time ->
                RunningOrderClock(eventDate, dayBreak = NIGHT_ENDS).slot(time).first
            }
        val cleaned =
            line
                .removePrefix(ACT_MARKER)
                .replace(SET_TIME_TAIL_PATTERN, "")
                .replaceFirst(LINEUP_LABEL_PREFIX, "")
                .trim()
        val role = if (sectionIsLive || LIVE_MARKER_PATTERN.containsMatchIn(cleaned)) ArtistRole.LIVE else ArtistRole.DJ
        return splitActs(cleaned)
            .map { part -> part.mapText { stripArtistSuffix(stripLineupBracket(it).replace(GEAR_LIVE_TAIL, "")) } }
            .filterNot { isUnannouncedAct(it.text) }
            .firstUnpaired()
            .map { ScrapedArtist(name = it.text, role = role, stage = stage, setStart = setStart, b2bWithPrevious = it.b2bWithPrevious) }
    }

    /**
     * Splits an act line at `b2b` and at `&`/`and`/`und` via [splitSegmentOnConjunctions] — never
     * inside a parenthesised name, whose brackets hold a member list or a Resident Advisor
     * disambiguator, not a second act.
     */
    private fun splitActs(line: String): List<SlotPart> =
        b2bParts(line) { if (it.contains('(')) listOf(it) else splitSegmentOnConjunctions(it) }
            .map { part -> part.mapText { it.trim() } }
            .filter { it.text.isNotBlank() }

    /**
     * True when [name] names no act yet: the shared non-artist predicate plus the venue's
     * `More TBA` — the `More ` prefix is dropped only when the rest is itself a placeholder, so
     * "More Ghost Than Man" is kept.
     */
    private fun isUnannouncedAct(name: String): Boolean = isNonArtistName(name) || isNonArtistName(name.replaceFirst(MORE_PREFIX, ""))

    companion object {
        /** Programme blocks at any depth of the programme column: pasted markup can nest one in another (quirk 4). */
        private const val EVENT_BLOCK_SELECTOR = "div#programmC $BLOCK_SELECTOR"

        /** The block's date cell — a `headerTxt` div, as opposed to the title's `headerTxt` paragraph. */
        private const val DATE_SELECTOR = "div.headerTxt"

        /** The block's title paragraph; its colour class names the room. */
        private const val TITLE_SELECTOR = "p.headerTxt"

        /** Lineup and section paragraphs: the content box's paragraphs other than the title, at any depth (quirk 4). */
        private const val LINEUP_LINE_SELECTOR = "div.programmCContentBox p:not(.headerTxt)"

        /** Prefix on the block's `id` attribute (`post-41724`). */
        private const val POST_ID_PREFIX = "post-"

        /** The venue's own bullet for a lineup entry. */
        private const val ACT_MARKER = "//"

        /** The machine a live set is played on, before its `Live`: `Maria Wildeis TC80 Live`. */
        private val GEAR_LIVE_TAIL = Regex("""(?<=\S)\s+[A-Z]{1,3}-?\d{2,4}\s+(?i:live)$""")

        /** `&nbsp;` as Jsoup renders it — normalised so name splitting sees ordinary spaces. */
        private const val NON_BREAKING_SPACE = '\u00A0'

        /** German weekday abbreviation + `D.M.` date, with or without the dot after the weekday. */
        private val DATE_PATTERN = Regex("""([A-Za-zÄÖÜäöü]{2})\.?\s*(\d{1,2})\.(\d{1,2})\.""")

        /** A section heading naming a floor rather than a billing group — `Main`, `Chill Floor`. */
        private val FLOOR_LABEL_PATTERN = Regex("""\bfloor\b|^main$""", RegexOption.IGNORE_CASE)

        /** The live-performance marker, on a section heading ("Live Band featuring") or an act ("… LIVE"). */
        private val LIVE_MARKER_PATTERN = Regex("""\blive\b""", RegexOption.IGNORE_CASE)

        /**
         * A trailing set time on an act line ("… LIVE from 21:00"): that act's set start, stripped
         * from the name, and the earliest of them stands in for the night's start ([earliestSlotTime]).
         */
        private val SET_TIME_TAIL_PATTERN = Regex("""\s+from\s+(\d{1,2}:\d{2})\s*$""", RegexOption.IGNORE_CASE)

        /** A leading series label on an act line ("Soundz of:  Guest DJs"), stripped so the act remains. */
        private val LINEUP_LABEL_PREFIX = Regex("""^[^:]{1,30}:\s+""")

        /** `HH:mm`, what a one-digit hour is padded to before parsing. */
        private const val CLOCK_LENGTH = 5

        /** The `More` in the venue's "More TBA" not-yet-announced marker. */
        private val MORE_PREFIX = Regex("""^more\s+""", RegexOption.IGNORE_CASE)
    }
}

/** A date and a 12-hour clock that close a title after a dash: `– 3RD JAN 12AM)`. Day, month, clock and meridiem. */
private val TITLE_END =
    Regex("""[-–—]\s*(\d{1,2})(?:st|nd|rd|th)?\s+(\p{L}{3,9})\s+(\d{1,2}(?::\d{2})?)\s*([ap]m)\s*\)?\s*$""", RegexOption.IGNORE_CASE)

/** The end a [title] states behind a dash, or `null` when it states none. `12AM` is the first minute of its day. */
private fun endInTitle(
    title: String,
    eventDate: LocalDate
): LocalDateTime? {
    val (day, monthName, clock, meridiem) = TITLE_END.find(title)?.destructured ?: return null
    val month = parseEnglishMonthAbbreviation(monthName.take(ENGLISH_MONTH_LENGTH)) ?: return null
    val lastDay = runCatching { MonthDay.of(month, day.toInt()) }.getOrNull() ?: return null
    val time = parseClock(if (':' in clock) clock else "$clock:00", meridiem) ?: return null
    return lastDayOfParty(eventDate, lastDay)?.atTime(time)
}

/** The length [parseEnglishMonthAbbreviation] reads. */
private const val ENGLISH_MONTH_LENGTH = 3

/** A WordPress post wrapper, one programme block. */
private const val BLOCK_SELECTOR = "div[id^=post-]"

/** The elements inside this block that match [cssQuery] and belong to no block nested in it (quirk 4). */
private fun Element.ownMatches(cssQuery: String): List<Element> = select(cssQuery).filter { it.closest(BLOCK_SELECTOR) === this }

/** The text of this block's own first [cssQuery] match, `null` when it has none or it is blank. */
private fun Element.ownText(cssQuery: String): String? = ownMatches(cssQuery).firstOrNull()?.text().blankToNull()
