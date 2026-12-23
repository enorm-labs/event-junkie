package de.norm.events.scraper.arcanoa

import de.norm.events.common.BERLIN
import de.norm.events.event.EventType
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.GERMAN_MONTH_NAMES
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.buildArtistsForEventType
import de.norm.events.scraper.dateTitleId
import de.norm.events.scraper.endOn
import de.norm.events.scraper.headlinersFromTitle
import de.norm.events.scraper.inferConcertVenueType
import de.norm.events.scraper.knownGenresInStyleTail
import de.norm.events.scraper.mapSkippingFailures
import de.norm.events.scraper.weekdayDayMonth
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.time.Clock
import java.time.LocalDate
import java.time.LocalTime

/**
 * Pure HTML parser for Arcanoa Berlin's 1990s `veranst.htm` programme page.
 *
 * Nested `<font>`/`<table>` soup with no classes, ids or per-event URLs, so nothing per-event
 * to select. What *is* stable is the month rhythm: a `font.gesperrt` heading naming the month
 * ("Juli"), then one `<p>` holding that month's entire programme as `<br>`-separated lines:
 *
 * ```
 * Live Musik:
 * Mi 22.07.Live: Mittelalter-Irish Folk - freie Bühne -SpielleuteSession
 * Do 23.07.Live: Lobitos - AfroLatinFolkJazzEthnoBluesSession
 * ```
 *
 * The parser selects the month heading, takes the "Live Musik" paragraph from the surrounding
 * `<td>`, and splits its **flat text** on the `Mo 22.07.Live:` entry marker — an entry runs
 * from one marker to the next. Anchoring on the date marker rather than `<br>` positions makes
 * multi-line entries (a wrapped style tail) fall out for free.
 *
 * Two other blocks in the same month cell are skipped by that scoping: the undated
 * weekly-programme boxes above the listing (the dated listing already carries every occurrence,
 * so expanding them per ADR-007's "Undated Recurring Programmes" rule would only duplicate) and
 * the "Mittelaltertreffen immer Mittwoch" recap below it, repeating Wednesdays already listed.
 *
 * Dates carry a German weekday but no year, so the year comes from the weekday via
 * [weekdayDayMonth]. Passed events stay on the page; they are dropped centrally at
 * persistence (`EventUpsertService`), so this parser returns every dated entry as-is.
 *
 * @see ArcanoaWebsiteImporter for the HTTP fetch orchestrator.
 * @see <a href="https://www.ssi-media.com/arcanoa/veranst.htm">Arcanoa programme</a>
 */
class ArcanoaOverviewPageScraper(
    /** Clock for weekday-based year inference; override in tests. */
    private val clock: Clock = Clock.system(BERLIN)
) {
    private val logger = KotlinLogging.logger {}

    /**
     * Parses all events from the programme page, one per dated line.
     *
     * @param baseUrl the URL the document was fetched from; every event's `sourceUrl`, since the
     * site has no per-event pages.
     */
    fun scrape(
        document: Document,
        baseUrl: String
    ): List<ScrapedEvent> {
        val monthBlocks = document.select("font.gesperrt").filter { it.text().trim() in GERMAN_MONTHS }
        logger.info { "Found ${monthBlocks.size} month block(s) on Arcanoa programme" }

        return monthBlocks.flatMap { heading -> parseMonthBlock(heading, baseUrl) }
    }

    /** Parses every dated entry in one month's "Live Musik" paragraph. */
    private fun parseMonthBlock(
        heading: Element,
        baseUrl: String
    ): List<ScrapedEvent> {
        val programme =
            heading.closest("td")?.select("p")?.firstOrNull { PROGRAMME_HEADING_PATTERN.containsMatchIn(it.text()) }
        if (programme == null) {
            logger.warn { "Month block '${heading.text()}' has no 'Live Musik' paragraph, skipping" }
            return emptyList()
        }

        // The page states one start time per month ("Veranstaltungsbeginn: 20 Uhr"), outside the programme
        // paragraph. A line that leads with its own hours overrides it.
        val startTime = parseStartTime(programme)

        return splitIntoEntries(normalizeText(programme.text())).mapSkippingFailures(logger, { entry -> "Arcanoa entry '${entry.body}'" }) { entry ->
            parseEntry(entry, startTime, baseUrl)
        }
    }

    /**
     * Splits a month paragraph's flat text into entries at each `Mo 22.07.Live:` marker. A body
     * runs from the end of its own marker to the start of the next, so a wrapped style tail stays
     * with its entry. Text before the first marker (the "Live Musik:" caption) is dropped.
     */
    private fun splitIntoEntries(text: String): List<ProgrammeEntry> {
        val markers = ENTRY_PATTERN.findAll(text).toList()
        return markers.mapIndexed { index, marker ->
            val bodyEnd = markers.getOrNull(index + 1)?.range?.first ?: text.length
            val (weekday, day, month) = marker.destructured
            ProgrammeEntry(
                weekday = weekday,
                day = day.toInt(),
                month = month.toInt(),
                body = text.substring(marker.range.last + 1, bodyEnd).trim()
            )
        }
    }

    /** Maps one programme entry onto a [ScrapedEvent], or `null` without an importable event. */
    private fun parseEntry(
        entry: ProgrammeEntry,
        startTime: LocalTime?,
        baseUrl: String
    ): ScrapedEvent? {
        val eventDate =
            entry.toEventDate() ?: run {
                logger.warn { "Could not parse date '${entry.day}.${entry.month}.' for '${entry.body}', skipping" }
                return null
            }

        // A "geschlossene Gesellschaft" is a private booking, not a public event — listed only to mark
        // the night as taken. Tested on the whole body: the marker also arrives as
        // `-- geschlossene Gesellschaft --` and behind a name (#1553).
        if (PRIVATE_FUNCTION_PATTERN.containsMatchIn(entry.body)) {
            logger.debug { "Arcanoa night on $eventDate is a private function ('${entry.body}'), skipping" }
            return null
        }
        // A closed day ("geschlossener Ruhetag") marks the venue shut, not a night (#6677).
        if (CLOSED_DAY_PATTERN.containsMatchIn(entry.body)) {
            logger.debug { "Arcanoa is closed on $eventDate ('${entry.body}'), skipping" }
            return null
        }
        if (isBarOpening(entry.body)) {
            logger.info { "Skipping Arcanoa bar opening on $eventDate ('${entry.body}'): out of scope" }
            return null
        }

        val (rawTitle, rawSubtitle) = splitTitleAndSubtitle(entry.text)
        val title = normalizeDashSpacing(rawTitle)
        if (title.isBlank()) {
            logger.warn { "Arcanoa entry on $eventDate has no title, skipping" }
            return null
        }

        val subtitle = rawSubtitle?.let { normalizeDashSpacing(it.trimStart('+', '-', ' ')) }?.takeIf { it.isNotBlank() }
        if (isWorkshopOnly(title, subtitle)) {
            logger.info { "Skipping Arcanoa workshop on $eventDate ('$title'): out of scope" }
            return null
        }
        val start = entry.start ?: startTime
        // An open stage, a jam or a SpielleuteSession is live music with no billed act, so it stays a concert (#2992).
        val reading = subtitle != null && READING_TAIL.containsMatchIn(subtitle)
        val eventType = if (reading) EventType.READING.name else inferConcertVenueType(title)
        val artists = if (reading) headlinersFromTitle(title) else parseArtists(title, subtitle, eventType)

        return ScrapedEvent(
            title = title,
            // The style tail ("HellCountryBlues", "Rock mit Sounds von Jazz u. Funk") is display prose, so it
            // stays the subtitle, and only the genre words it holds become the genre.
            subtitle = subtitle,
            genre = knownGenresInStyleTail(subtitle),
            eventType = eventType,
            eventDate = eventDate,
            startTime = start,
            endDate = entry.endDate(eventDate, start),
            endTime = entry.end,
            // No per-event pages on this single-page site — the programme page is the source.
            sourceUrl = baseUrl,
            sourceId = EventSource.ARCANOA.dateTitleId(eventDate, title),
            artists = artists
        )
    }

    /**
     * Splits an entry body into title and the style/description tail.
     *
     * The venue writes `"<act> - <style>"` with inconsistent spacing around the dash, so the
     * separator is picked in two tiers: a fully spaced `" - "` first, else a dash with whitespace
     * on one side (`"Klonn -dadaistische KlangWelten"`). The tiers matter — the first half-spaced
     * dash would cut `"ARCANOA- Open Stage - SingerSongwriter"` after "ARCANOA". A dash with no
     * whitespace is never a separator, keeping "Mittelalter-Irish Folk" whole. A colon wins over
     * the dash when it comes first, so a labelled line ("JAM für Alle: 19-21 Uhr: Songwriting
     * workshop …") is titled by its label, not the whole blurb.
     */
    private fun splitTitleAndSubtitle(body: String): Pair<String, String?> {
        val dash = SPACED_DASH_PATTERN.find(body) ?: HALF_SPACED_DASH_PATTERN.find(body)
        val colon = body.indexOf(':').takeIf { it >= 0 && (dash == null || it < dash.range.first) }
        val separator = colon?.let { it..it } ?: dash?.range ?: return body.trim() to null
        return body.substring(0, separator.first).trim() to body.substring(separator.last + 1).blankToNull()
    }

    /**
     * The headline act(s) named by the [title], or none for the venue's recurring formats. The
     * title is the only artist signal, and for a live-music venue usually right ("Mojo Substrat",
     * "Jesse Cotton Stone"). But roughly half the nights are standing formats whose "act" is the
     * format — the Monday open stage, the Wednesday medieval session, the Tuesday jam — which must
     * not be minted as artists, so [RECURRING_FORMAT_PATTERN] drops them.
     */
    private fun parseArtists(
        title: String,
        subtitle: String?,
        eventType: String
    ): List<ScrapedArtist> =
        buildArtistsForEventType(title, subtitle, eventType)
            .filterNot { RECURRING_FORMAT_PATTERN.containsMatchIn(it.name) }

    /**
     * The month block's shared "Veranstaltungsbeginn: 20 Uhr" start time, or `null`. The line sits
     * outside the [programme] paragraph but inside the same month cell, so the search widens to that cell.
     */
    private fun parseStartTime(programme: Element): LocalTime? {
        val match = START_TIME_PATTERN.find((programme.closest("td") ?: programme).text()) ?: return null
        val (hour, minute) = match.destructured
        return runCatching { LocalTime.of(hour.toInt(), minute.toIntOrNull() ?: 0) }.getOrNull()
    }

    /** One dated line of a month's programme, before its body is mapped onto event fields. */
    private inner class ProgrammeEntry(
        val weekday: String,
        val day: Int,
        val month: Int,
        val body: String
    ) {
        /** The night's own hours leading [body] ([TIME_RANGE_PREFIX], [FROM_HOUR_PREFIX]), or `null`. */
        private val leadingHours = TIME_RANGE_PREFIX.find(body) ?: FROM_HOUR_PREFIX.find(body)

        /** [body] without its leading hours: the title and the style tail. */
        val text: String = leadingHours?.let { body.substring(it.range.last + 1) } ?: body

        /** The start the leading hours give, or `null` for the month's start time. */
        val start: LocalTime? = clockTime(leadingHours?.groups[1], leadingHours?.groups[2])

        /** The end the leading hours give, or `null`. */
        val end: LocalTime? =
            leadingHours?.takeIf { it.groups.size > END_HOUR_GROUP }?.let {
                clockTime(
                    it.groups[END_HOUR_GROUP],
                    it.groups[END_HOUR_GROUP + 1]
                )
            }

        /** The day [end] falls on, for a night on [eventDate] that starts at [start]. */
        fun endDate(
            eventDate: LocalDate,
            start: LocalTime?
        ): LocalDate? = end?.let { endOn(eventDate, start, it) }

        /** The entry's date, year inferred from its weekday; `null` when day/month are invalid. */
        fun toEventDate(): LocalDate? = weekdayDayMonth(weekday, day, month, clock)
    }

    companion object {
        /** The clock time an [hour] group and an optional [minute] group name, or `null` without a valid one. */
        private fun clockTime(
            hour: MatchGroup?,
            minute: MatchGroup?
        ): LocalTime? = hour?.let { runCatching { LocalTime.of(it.value.toInt(), minute?.value?.toInt() ?: 0) }.getOrNull() }

        /** Collapses runs of whitespace, including the non-breaking spaces the page uses for indentation. */
        private val WHITESPACE_RUN = Regex("""[\s ]+""")

        private fun normalizeText(text: String): String = text.replace(WHITESPACE_RUN, " ").trim()

        /**
         * Pads a dash with whitespace on at least one side out to `" - "`, so `"Klonn -dadaistische"`
         * and `"ARCANOA- Open Stage"` read the same. A dash with no surrounding whitespace is part of
         * a name ("Mittelalter-Irish Folk") and untouched.
         */
        private val UNEVEN_DASH = Regex("""\s+-\s*|\s*-\s+""")

        private fun normalizeDashSpacing(text: String): String = text.replace(UNEVEN_DASH, " - ").trim()

        /** German month names, as rendered in the `font.gesperrt` block headings. */
        private val GERMAN_MONTHS: Set<String> = GERMAN_MONTH_NAMES.toSet()

        /** The caption identifying a month block's programme paragraph ("Live Musik:"). */
        private val PROGRAMME_HEADING_PATTERN = Regex("""Live\s*Musik""", RegexOption.IGNORE_CASE)

        /**
         * Opens a programme entry: a German weekday abbreviation, a `DD.MM.` date, and the venue's
         * redundant "Live:" label — `"Mi 22.07.Live: "`. The label and a dot after the weekday (`"So. 06.12. Live:"`)
         * are optional.
         */
        private val ENTRY_PATTERN =
            Regex("""\b(Mo|Di|Mi|Do|Fr|Sa|So)\.?\s+(\d{1,2})\.(\d{1,2})\.\s*(?:Live\s*:)?\s*""")

        /** The month block's shared start time, e.g. "Veranstaltungsbeginn: 20 Uhr" or "20.30 Uhr". */
        private val START_TIME_PATTERN =
            Regex("""Veranstaltungsbeginn:\s*(\d{1,2})(?:[.:](\d{2}))?\s*Uhr""", RegexOption.IGNORE_CASE)

        /**
         * A night's own hours leading its line: `"19-21Uhr: Songwriting workshop …"`, `"19-21 h: …"`,
         * `"15-20 Uhr Handwerker-Mittelalter-Markt"`. It replaces the month's start time and is no title:
         * the colon would otherwise make it one (#2707, #6677).
         */
        private val TIME_RANGE_PREFIX =
            Regex(
                """^(\d{1,2})(?:[.:](\d{2}))?(?:\s*-\s*(\d{1,2})(?:[.:](\d{2}))?)?\s*(?:Uhr|h)\b\s*[:-]?\s*""",
                RegexOption.IGNORE_CASE
            )

        private const val END_HOUR_GROUP = 3

        /** A start alone, with no colon after it: `"ab 18 Uhr Zarras - Lesung …"` (event 15277). */
        private val FROM_HOUR_PREFIX = Regex("""^ab\s+(\d{1,2})(?:[.:](\d{2}))?\s*Uhr\s+""", RegexOption.IGNORE_CASE)

        /** A style tail that names a reading, whose title is then the reader: `"Lesung "Mieser Strudel ohne Sahne""`. */
        private val READING_TAIL = Regex("""^lesung\b""", RegexOption.IGNORE_CASE)

        /** A dash with whitespace on both sides — the cleanest title/style separator. */
        private val SPACED_DASH_PATTERN = Regex("""\s+-\s+""")

        /** A dash with whitespace on exactly one side — the fallback separator. */
        private val HALF_SPACED_DASH_PATTERN = Regex("""\s-|-\s""")

        /**
         * A night that is only a workshop: its [title] names a `Workshop` or `Werkstatt`, and no performance follows it.
         * EVENT_SCOPE.md §3.2 keeps a workshop out and karaoke, an open stage or a jam in, so
         * `Songwriting workshop mit Dave - danach Karaoke` stays.
         */
        private fun isWorkshopOnly(
            title: String,
            subtitle: String?
        ): Boolean = WORKSHOP.containsMatchIn(title) && listOfNotNull(title, subtitle).none { PERFORMANCE.containsMatchIn(it) }

        /** A workshop named in a title: `Songwriting workshop`, `Liederwerkstatt`. */
        private val WORKSHOP = Regex("""workshop|werkstatt""", RegexOption.IGNORE_CASE)

        /** A performance that follows a workshop on the same night: karaoke, an open stage, a jam, a session or a concert. */
        private val PERFORMANCE =
            Regex("""karaoke|open\s*stage|freie\s+bühne|\bjam|session|konzert""", RegexOption.IGNORE_CASE)

        /**
         * The bar open with a cocktail offer and no performance: `Cocktail Weltfrieden: speziell kreative Überraschungscocktails`
         * (events 7723, 20795, 20796). EVENT_SCOPE.md §5 keeps a bar's opening hours out.
         */
        private fun isBarOpening(body: String): Boolean =
            COCKTAIL.containsMatchIn(body) && !PERFORMANCE.containsMatchIn(body) && !LIVE_ACT.containsMatchIn(body)

        private val COCKTAIL = Regex("""cocktail""", RegexOption.IGNORE_CASE)

        /** A billed act beside a cocktail offer: `Lobitos live - Latin & Cocktails`. */
        private val LIVE_ACT = Regex("""\blive\b|\bband\b|\bdj\b""", RegexOption.IGNORE_CASE)

        /** A night the venue is booked for a private party, not a public event. */
        private val PRIVATE_FUNCTION_PATTERN = Regex("""geschlossene\s+Gesellschaft""", RegexOption.IGNORE_CASE)

        /** A day the venue is shut: `"geschlossener Ruhetag"`, or a line that opens with `geschlossen`. */
        private val CLOSED_DAY_PATTERN = Regex("""ruhetag|^[-\s]*geschlossen\b""", RegexOption.IGNORE_CASE)

        /**
         * Arcanoa's standing weekly formats, programmes rather than performers: the Monday/Tuesday
         * open stage (`freie Bühne`) and jam, the Wednesday `SpielleuteSession` medieval night (also billed as its style,
         * `Irish Folk`, events 18706, 18711, 18716), the Liedermacher
         * festival, the songwriting workshop, and the venue's own name leading its house nights.
         * Venue-local rather than in the shared `NON_ARTIST_NAMES` denylist — every entry is specific
         * to this programme. Matched as a
         * substring on an already-split act name, so a co-billed real act survives. `jam session`
         * beside `\bjam\b` is not redundant: the venue also writes "JamSession" run-together, where
         * the trailing boundary `\bjam\b` needs is absent — and a bare `\bjam` prefix would swallow
         * "Jamiroquai".
         */
        private val RECURRING_FORMAT_PATTERN =
            Regex(
                """\barcanoa\b|open\s*stage|freie\s+bühne|\bjam[\s-]*session\b|\bjam\b|spielleute|mittelalter|irish\s+folk""" +
                    """|liedermacherfestival|singersongwriter|workshop|\ba\s+night\s+of\b""",
                RegexOption.IGNORE_CASE
            )
    }
}
