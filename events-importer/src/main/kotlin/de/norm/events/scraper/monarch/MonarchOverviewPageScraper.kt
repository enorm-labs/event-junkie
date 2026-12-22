package de.norm.events.scraper.monarch

import de.norm.events.event.EventType
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.WHITESPACE
import de.norm.events.scraper.buildArtistsForEventType
import de.norm.events.scraper.dateCheckedAgainstWeekday
import de.norm.events.scraper.dateOrNull
import de.norm.events.scraper.dateTitleId
import de.norm.events.scraper.hrefAt
import de.norm.events.scraper.inferUnmarkedTitleType
import de.norm.events.scraper.isDitixEventPage
import de.norm.events.scraper.isNonArtistName
import de.norm.events.scraper.mapEventType
import de.norm.events.scraper.parseEventStatus
import de.norm.events.scraper.parseGermanWeekday
import de.norm.events.scraper.parseListing
import de.norm.events.scraper.stripTitleStatusMarker
import de.norm.events.scraper.textAt
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.time.LocalDate
import java.time.LocalTime

/**
 * Pure HTML parser for Monarch Berlin's retro `programm.php` event page.
 *
 * Hand-coded PHP with **no semantic structure**: the whole programme is one page of flat
 * presentational `<div>` blocks, one per event, no per-event URLs. Each block carries:
 * - a leading bold date line — `Weekday DD/MM/YYYY-HH:MM` ("Samstag 11/07/2026-18:30"). The time
 * can be missing ("Samstag 24/10/2026-") while the venue fills an entry in, and such an event is
 * kept with no start time (#1962);
 * - a title cell `td#td1`, where a trailing `(KONZERT)` marks a concert and a leading
 * `ABGESAGT` a cancellation. An unmarked title of three or more acts joined by spaced dashes
 * (`THE HAND CUTS - GÜNTHER AND THE JAUCHS - BLUTCYPHER`) is a concert bill too, and so is a night's name dashed to one act
 * that plays `LIVE` (`CITY SLANG XMAS - PARTY DOZEN LIVE`, #5265). The bold line below it is empty, except that an external organiser's
 * night can carry its name there under a `Veranstalter*in` label with `td#td1` blank (#2045); and
 * - an optional external "Ticket Vorverkauf" shop link (eventim, dice, ra.co, …). A ditix event
 *   page there becomes the night's `sourceUrl`, which the importer reads.
 *
 * Parsing anchors on the one stable handle: the title cell's `id=td1`. The enclosing block is
 * its nearest `<div>` ancestor, supplying date line and ticket link. The date carries a full
 * four-digit year, so the weekday only checks it ([dateCheckedAgainstWeekday]). Stale past events stay listed and are dropped
 * centrally at persistence (`EventUpsertService`), so every dated block is returned as-is.
 *
 * The secondary `td.tom` cell mixes real support lineups with pay-at-door notes ("Abendkasse")
 * and free-text blurbs with no structural separator, so it is intentionally not parsed for
 * artists — only a concert's title-derived headliner is extracted, avoiding notes minted as artists.
 *
 * @see MonarchWebsiteImporter for the HTTP fetch orchestrator.
 * @see <a href="https://kottimonarch.de/programm.php">Monarch programme</a>
 */
class MonarchOverviewPageScraper {
    private val logger = KotlinLogging.logger {}

    /**
     * Parses all events from the programme page, one per event block.
     *
     * @param baseUrl the URL the document was fetched from, each event's `sourceUrl`.
     */
    fun scrape(
        document: Document,
        baseUrl: String
    ): List<ScrapedEvent> {
        val titleCells = document.select("td#td1")
        return titleCells.parseListing(logger, "Monarch event") { cell ->
            parseEvent(cell, baseUrl)
        }
    }

    /** Parses one event block (anchored on its `td#td1` title cell) into a [ScrapedEvent]. */
    private fun parseEvent(
        titleCell: Element,
        baseUrl: String
    ): ScrapedEvent? {
        val block = titleCell.closest("div") ?: return null

        // The date line is the block's leading bold text ("Samstag 11/07/2026-18:30").
        val dateText = block.selectFirst("b")?.text().orEmpty()
        val eventDate = parseDate(dateText)
        if (eventDate == null) {
            logger.warn { "Could not parse Monarch date from '$dateText', skipping" }
            return null
        }

        val rawTitle = titleCell.text().trim().ifBlank { secondTitleLine(titleCell) }
        val title = cleanTitle(rawTitle)
        if (title.isBlank()) {
            logger.warn { "Monarch event on $eventDate has no title, skipping" }
            return null
        }

        val startTime = parseStartTime(dateText)
        val titleBill = dashedBill(rawTitle, title) ?: liveBill(rawTitle, title)
        // "(KONZERT)" is the venue's authoritative concert marker. An unmarked event never defaults to
        // CONCERT, so its name is not minted as a headliner ([inferUnmarkedTitleType]).
        val eventType =
            if (KONZERT_PATTERN.containsMatchIn(rawTitle)) {
                mapEventType("konzert")
            } else if (titleBill != null) {
                EventType.CONCERT.name
            } else {
                unmarkedType(rawTitle, startTime, block.textAt("td.tom").orEmpty())
            }
        // "ABGESAGT" in the raw title flags a cancellation.
        val status = parseEventStatus(rawTitle)

        // The ticket link is the external "Ticket Vorverkauf" anchor; artist info links inside td.tom
        // carry only an icon (no text), so they never match here.
        val ticketUrl = block.hrefAt("a:contains(Vorverkauf)")

        return ScrapedEvent(
            title = title,
            eventType = eventType,
            eventDate = eventDate,
            startTime = startTime,
            // The site has no page per night; a ditix ticket page is the one page a night can have.
            sourceUrl = ticketUrl?.takeIf(::isDitixEventPage) ?: baseUrl,
            sourceId = EventSource.MONARCH.dateTitleId(eventDate, title),
            ticketUrl = ticketUrl,
            status = status,
            // Only a concert's title names the headliner; parties/club nights extract none, and a numbered session names none either.
            artists =
                when {
                    titleBill != null -> titleBill.map { ScrapedArtist(name = it, titleDerived = true) }
                    NUMBERED_SESSION.matches(title) -> emptyList()
                    else -> buildArtistsForEventType(title, subtitle = null, eventType = eventType)
                }
        )
    }

    /**
     * The type of an event without the concert marker: a title cue first. Else the venue's club
     * nights give themselves away (#2992): they start at 21:00 or later, while its concerts start
     * earlier, or the blurb calls the night a party or names its dancefloor. Otherwise `OTHER`.
     */
    private fun unmarkedType(
        rawTitle: String,
        startTime: LocalTime?,
        blurb: String
    ): String {
        val fromTitle = inferUnmarkedTitleType(rawTitle)
        val clubNight = (startTime != null && startTime >= CLUB_NIGHT_START) || CLUB_NIGHT_BLURB.containsMatchIn(blurb)
        return if (fromTitle == EventType.OTHER.name && clubNight) EventType.PARTY.name else fromTitle
    }

    /**
     * The acts of an unmarked title that bills three or more names joined by spaced dashes, or `null`. Two parts stay a
     * night's name (`CHEERS QUEERS – CSD EDITION`); a dash inside the shared splitter is never an act boundary.
     */
    private fun dashedBill(
        rawTitle: String,
        title: String
    ): List<String>? {
        if (KONZERT_PATTERN.containsMatchIn(rawTitle) || inferUnmarkedTitleType(rawTitle) != EventType.OTHER.name) return null
        val acts = title.split(DASHED_BILL).map { it.trim() }.filter { it.isNotEmpty() && !isNonArtistName(it) }
        return acts.takeIf { it.size >= MIN_DASHED_ACTS }
    }

    /**
     * The act of an unmarked two-part dashed title whose second part ends in `LIVE`, or `null`: `CITY SLANG XMAS - PARTY DOZEN LIVE`
     * bills `PARTY DOZEN`. The title's own type is not asked, because the act's name can read as a party's (#5265).
     */
    private fun liveBill(
        rawTitle: String,
        title: String
    ): List<String>? {
        if (KONZERT_PATTERN.containsMatchIn(rawTitle)) return null
        val parts = title.split(DASHED_BILL).map { it.trim() }
        if (parts.size != 2 || parts.first().isEmpty()) return null
        val (act) = LIVE_SUFFIX.matchEntire(parts.last())?.destructured ?: return null
        return listOf(act).takeUnless { isNonArtistName(act) }
    }

    /** The bold line in the title table's second row, or empty when the table has none. */
    private fun secondTitleLine(titleCell: Element): String =
        titleCell
            .closest("table")
            ?.select("tr")
            ?.getOrNull(1)
            ?.selectFirst("b")
            ?.text()
            ?.trim()
            .orEmpty()

    /** The calendar date from a "Weekday DD/MM/YYYY-HH:MM" line, checked against its weekday, or `null` when absent/invalid. */
    private fun parseDate(dateText: String): LocalDate? {
        val (day, month, year) = DATE_TIME_PATTERN.find(dateText)?.destructured ?: return null
        return runCatching { LocalDate.of(year.toInt(), month.toInt(), day.toInt()) }
            .getOrNull()
            ?.let { dateCheckedAgainstWeekday(it, parseGermanWeekday(LEADING_WEEKDAY.find(dateText)?.value), dateText) }
    }

    /** The start time from a "Weekday DD/MM/YYYY-HH:MM" line, or `null` when absent/invalid. */
    private fun parseStartTime(dateText: String): LocalTime? {
        val match = DATE_TIME_PATTERN.find(dateText) ?: return null
        val hour = match.groupValues[HOUR_GROUP].toIntOrNull() ?: return null
        val minute = match.groupValues[MINUTE_GROUP].toInt()
        return dateOrNull { LocalTime.of(hour, minute) }
    }

    /**
     * Strips the "(KONZERT)" type marker, then a leading or trailing "ABGESAGT" flag with its separator ("ABGESAGT - …", #4981).
     * The venue shouts its titles but leaves an umlaut small (`GEWöHNLICHER`), which reads as styled and is never
     * de-shouted, so that umlaut is capitalised first (#4996).
     */
    private fun cleanTitle(rawTitle: String): String =
        stripTitleStatusMarker(
            rawTitle
                .replace(SMALL_UMLAUT_IN_CAPITALS) { it.value.uppercase() }
                .replace(KONZERT_PATTERN, " ")
                .replace(WHITESPACE, " ")
                .trim()
        )

    companion object {
        /**
         * The block's date line "<Weekday> DD/MM/YYYY-HH:MM", capturing day, month, year, hour and
         * minute. The weekday prefix is read by [LEADING_WEEKDAY]. The time is optional, but the
         * dash is not, so only the date line matches.
         */
        private val DATE_TIME_PATTERN = Regex("""(\d{1,2})/(\d{1,2})/(\d{4})-(?:(\d{1,2}):(\d{2}))?""")

        /** The weekday the date line opens with: "Samstag" in "Samstag 11/07/2026-18:30". */
        private val LEADING_WEEKDAY = Regex("""^\p{L}+""")
        private const val HOUR_GROUP = 4
        private const val MINUTE_GROUP = 5

        /** The earliest start of a club night; every concert on the programme starts before it. */
        private val CLUB_NIGHT_START: LocalTime = LocalTime.of(21, 0)

        /** A spaced dash between two acts of an unmarked bill. */
        private val DASHED_BILL = Regex("""\s+[-–]\s+""")
        private const val MIN_DASHED_ACTS = 3

        /** An act's name followed by the word `LIVE`: `PARTY DOZEN LIVE`. */
        private val LIVE_SUFFIX = Regex("""^(.*\S)\s+live$""", RegexOption.IGNORE_CASE)

        /** A blurb that calls the night a party ("Pop-Party") or names its dancefloor. */
        private val CLUB_NIGHT_BLURB = Regex("""party|dance\s?floor""", RegexOption.IGNORE_CASE)

        /**
         * A small `ä`, `ö` or `ü` after a capital, before a capital or the word's end: `GEWöHNLICHER`, `GEBRüDER`. A word in
         * mixed case (`Gebrüder`) has a small neighbour, and `ß` has no capital the venue would write.
         */
        private val SMALL_UMLAUT_IN_CAPITALS = Regex("""(?<=\p{Lu})[äöü](?=\p{Lu}|(?!\p{L}))""")

        /** The "(KONZERT)" concert marker suffix, case-insensitive. */
        private val KONZERT_PATTERN = Regex("""\(\s*konzert\s*\)""", RegexOption.IGNORE_CASE)

        /** An edition of a series, which names no act: `LEAKED SESSION 04`. `Session Victim` and `Berlin Session Strings` carry no number. */
        private val NUMBERED_SESSION = Regex("""\S.*\ssession\s+\d+""", RegexOption.IGNORE_CASE)
    }
}
