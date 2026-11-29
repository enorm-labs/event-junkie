package de.norm.events.scraper.peteredel

import de.norm.events.event.ArtistRole
import de.norm.events.event.EventStatus
import de.norm.events.event.EventType
import de.norm.events.scraper.DOORS_LABELS
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.NUMERIC_DAY_MONTH
import de.norm.events.scraper.PRESENTED_BY_WORDS
import de.norm.events.scraper.START_LABELS
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.attrAt
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.buildArtistList
import de.norm.events.scraper.childrensShowPhrase
import de.norm.events.scraper.cleanEventTitle
import de.norm.events.scraper.dashedQuotedShowActs
import de.norm.events.scraper.dateTitleId
import de.norm.events.scraper.descriptionText
import de.norm.events.scraper.extractSupportFromSubtitle
import de.norm.events.scraper.forChildrenIf
import de.norm.events.scraper.inferUnmarkedTitleType
import de.norm.events.scraper.inferVenueFormatType
import de.norm.events.scraper.isClosedToPublic
import de.norm.events.scraper.isNonArtistName
import de.norm.events.scraper.knownGenresInStyleTail
import de.norm.events.scraper.knownSoloPerformer
import de.norm.events.scraper.labelledClock
import de.norm.events.scraper.parseGermanMonthAbbreviation
import de.norm.events.scraper.parseLabelledPrices
import de.norm.events.scraper.parseNumericDate
import de.norm.events.scraper.parsePriceValue
import de.norm.events.scraper.parseTime
import de.norm.events.scraper.parseTitleStatus
import de.norm.events.scraper.peteredel.PeterEdelOverviewPageScraper.Companion.DESCRIPTION_CUES
import de.norm.events.scraper.peteredel.PeterEdelOverviewPageScraper.Companion.VENUE_FORMAT_KEYWORDS
import de.norm.events.scraper.peteredel.PeterEdelOverviewPageScraper.Companion.bookingNoteAndSubtitle
import de.norm.events.scraper.resolveUrl
import de.norm.events.scraper.splitSupportActs
import de.norm.events.scraper.stripArtistSuffix
import de.norm.events.scraper.textAt
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.time.LocalDate
import java.time.LocalTime

/**
 * Pure HTML parser for Kulturhaus Peter Edel's Umbraco events page.
 *
 * The whole programme, more than a year out, is one `/events/` page: an Umbraco grid, a flat
 * ordered stream of two child kinds — a plain `<div>` with an `<h1>` month heading (`AUGUST 2026`),
 * and a `div.box-rc-dark-grey` holding one event in three Bootstrap columns:
 *
 * ```
 * .col-md-2   <h3>DO | 20.08.</h3>            ← weekday + year-less day.month, then the flyer
 * .col-md-8   <h3><a href="…">TITLE</a></h3>
 * <p>Support: Sian Able</p>       ← optional subtitle (support act, tour or format)
 * <div class="text-block">…</div> ← description
 * <p>Einlass: 19:00 Uhr Beginn: 20:00 Uhr Tickets: … Präsentiert von: …</p>
 * <p><span>Unbestuhlt</span> <span>Keine Sitzplatzgarantie</span></p>
 * .col-md-2   <h3>Tickets: 25,00€</h3>        ← the clean, structured price
 * <p>(zzgl. VVK-Gebühr) Abendkasse: 32 Euro …</p>
 * ```
 *
 * **The dates carry no year; the month headings supply it.** The parser walks the grid in order
 * and applies the latest heading's year to every box beneath it. Day and month come from the box,
 * so a row filed under the wrong heading keeps its own date.
 *
 * **Boxes above the first heading are still real events** (#498): the venue retires the current
 * month's heading as the month winds down. Those boxes take their year from the first heading
 * *below* them — the listing is chronological, so a box whose month is at or before the heading's
 * shares its year, one after it belongs to the year before (a December box above `JANUAR 2027` is
 * 2026). Only the month is compared, which survives the venue's occasional out-of-order pair within
 * a month. The year is never inferred from the clock: a box with no heading below it, or under a
 * heading whose month will not parse, is skipped — inventing a year is worse than dropping a row
 * visibly.
 *
 * - **Prices come from the third column, not the prose.** The middle column's `Tickets:` line is
 * hand-written and sometimes carries a sale-start date ("Tickets: Ab 17.04.26 …") that would parse
 * as a number. The third column is the venue's structured rendering; its text, minus the "Für mehr
 * Infos hier klicken" call to action, is kept verbatim as [ScrapedEvent.priceNote] — preserving
 * `Ab …` from-prices, per-row tiers ("30 Euro / 35 Euro") and `zzgl.`/`inkl. VVK-Gebühr`, which
 * the two numeric fields cannot express.
 * - **A cancelled event is marked twice** — `[Abgesagt!]` on the title and `Leider abgesagt!` in
 * the ticket column. Either sets `CANCELLED`; the marker is stripped from the stored title so it
 * stays out of the `sourceId` and the event keeps its identity if reinstated. A postponed one carries
 * `[Achtung: Terminverschiebung!]` on the date it left, which sets `POSTPONED` and is stripped the same way.
 * - **Doors and start are a labelled pair**, separate ("Einlass: 19:00 Uhr Beginn: 20:00 Uhr") or
 * collapsed ("Beginn & Einlass: 18:00 Uhr"), occasionally transposed — `orderDoorsBeforeStart`
 * corrects that at the persistence boundary.
 *
 * Typing: [VENUE_FORMAT_KEYWORDS] for the formats the house names in its own words, then
 * [inferUnmarkedTitleType] over title and subtitle. A support billing then makes a concert, and
 * last the blurb's own words decide ([DESCRIPTION_CUES], #2992). Else `OTHER` — never a default
 * `CONCERT`, which would also mint the event's name as a headliner. For the same reason [buildArtistList] takes an act
 * only where a support billing confirms one, so "Tanztee im PETER EDEL" is not an artist. A quoted show after a dash confirms
 * one too, `FIL - "Lieder of the world"`: the act is the part before it ([dashedQuotedShowActs]). A concert has three
 * more confirmations ([concertActNames]): a `- mit <name>` tail, a tour, and a quoted work in the subtitle.
 * A booking note in the subtitle slot (`ZUSATZSHOW!`, `Terminverschiebung …`, `Hinweis: … verschoben …`, a leading
 * `+++ … +++`) goes to [ScrapedEvent.statusNote], and the rest of the paragraph stays the subtitle ([bookingNoteAndSubtitle]). Seating
 * badges ("Bestuhlt", "Freie Platzwahl") are dropped on purpose: seating is not part of the event model.
 *
 * @see PETER_EDEL_LIMITATIONS for what the venue does not publish.
 * @see PeterEdelWebsiteImporter for the HTTP fetch orchestrator.
 * @see <a href="https://www.peteredel.de/events/">Kulturhaus Peter Edel</a>
 */
@Suppress("LongComment") // The grid is hand-authored rich text, and this block is the shape the parser walks.
class PeterEdelOverviewPageScraper {
    private val logger = KotlinLogging.logger {}

    /**
     * Parses every event from the programme page, in listing order.
     *
     * @param baseUrl the URL the document was fetched from, stored as each event's
     * [ScrapedEvent.sourceUrl] — the venue publishes no per-event page.
     */
    fun scrape(
        document: Document,
        baseUrl: String
    ): List<ScrapedEvent> {
        // Only the grid that holds events: a second, event-less .grid-section has headings
        // that must not set the running year.
        val children = document.select(".grid-section:has(> div.$EVENT_BOX_CLASS) > div")
        logger.info { "Found ${children.count { it.hasClass(EVENT_BOX_CLASS) }} event box(es) on the Peter Edel programme" }

        // Boxes above this take their year from it; -1 when the page has no heading at all,
        // which leaves every box undated.
        val firstHeading = children.indexOfFirst { !it.hasClass(EVENT_BOX_CLASS) && headingYear(it) != null }

        var year: Int? = null
        val events = mutableListOf<ScrapedEvent>()
        for ((index, child) in children.withIndex()) {
            if (!child.hasClass(EVENT_BOX_CLASS)) {
                year = headingYear(child) ?: year
            } else {
                val boxYear = if (index < firstHeading) yearAboveFirstHeading(children[firstHeading], child) else year
                parseBoxSafely(child, boxYear, baseUrl)?.let(events::add)
            }
        }
        return events
    }

    /**
     * The year for a box above the page's first month heading: the heading's own year when the
     * box's month is at or before it, the year before when after — a December box above
     * `JANUAR 2027` is 2026.
     *
     * `null` when either month is unreadable, so the box is dropped with the usual warning
     * rather than dated by a guess.
     */
    private fun yearAboveFirstHeading(
        heading: Element,
        box: Element
    ): Int? {
        val year = headingYear(heading)
        // Headings spell the month out; the first three letters are what parseGermanMonthAbbreviation
        // recognises — true for all twelve, `MÄRZ` included.
        val headingMonth =
            heading
                .textAt("h1")
                ?.trimStart()
                ?.take(GERMAN_MONTH_PREFIX)
                ?.let(::parseGermanMonthAbbreviation)
                ?.value
        val boxMonth =
            box
                .select(".row > .column")
                .getOrNull(DATE_COLUMN)
                ?.let { NUMERIC_DAY_MONTH.find(it.textAt("h3").orEmpty()) }
                ?.groupValues
                ?.get(2)
                ?.toInt()
        return if (year == null || headingMonth == null || boxMonth == null) {
            null
        } else if (boxMonth <= headingMonth) {
            year
        } else {
            year - 1
        }
    }

    /** The year of a `AUGUST 2026` month heading, or `null` when this child is no heading. */
    private fun headingYear(child: Element): Int? =
        child.textAt("h1")?.let {
            HEADING_YEAR
                .find(it)
                ?.groupValues
                ?.get(1)
                ?.toInt()
        }

    @Suppress("TooGenericExceptionCaught") // Intentional: skip individual malformed boxes without aborting the whole import
    private fun parseBoxSafely(
        box: Element,
        year: Int?,
        baseUrl: String
    ): ScrapedEvent? =
        try {
            parseBox(box, year, baseUrl)
        } catch (e: Exception) {
            logger.warn(e) { "Failed to parse Peter Edel event box, skipping" }
            null
        }

    /** Parses one event box, or `null` when it has no title, no usable date, or no month heading above it. */
    private fun parseBox(
        box: Element,
        year: Int?,
        baseUrl: String
    ): ScrapedEvent? {
        val columns = box.select(".row > .column")
        if (columns.size < MAIN_COLUMN + 1) return null
        val dateColumn = columns[DATE_COLUMN]
        val main = columns[MAIN_COLUMN].children().firstOrNull() ?: return null
        val ticketColumn = columns.getOrNull(TICKET_COLUMN)

        val heading = main.selectFirst("h3") ?: return null
        val rawTitle = heading.text().trim()
        val cleanedTitle = cleanEventTitle(rawTitle.replace(CANCELLED_TITLE_MARKER, "").replace(POSTPONED_TITLE_MARKER, ""))
        val title = cleanedTitle.text
        if (title.isBlank()) {
            logger.warn { "No title in Peter Edel event box, skipping" }
            return null
        }

        val eventDate = parseEventDate(dateColumn, year)
        if (eventDate == null) {
            logger.warn { "No usable date for Peter Edel event '$title' (heading year $year), skipping" }
            return null
        }

        val (bookingNote, subtitle) = bookingNoteAndSubtitle(subtitleLines(main))
        val support = extractSupportFromSubtitle(subtitle)
        val info = infoParagraph(main)?.text().orEmpty()
        if (isClosedToPublic(info) || isClosedToPublic(ticketColumn?.text())) {
            logger.info { "Skipping Peter Edel event '$title': closed to the public" }
            return null
        }
        val (doors, start) = parseTimes(info)
        val note = priceNote(ticketColumn)
        val description = main.textAt(".text-block .text-container")
        val eventType = typeOf(title, subtitle, hasSupport = support.isNotEmpty(), description = description)
        return ScrapedEvent(
            title = title,
            subtitle = subtitle,
            genre = danceCafeGenre(subtitle),
            description = description,
            eventType = eventType,
            // A comedian headliner can still type an untyped night: FIL (#4007).
            typeIsFallback = eventType == EventType.OTHER.name,
            eventDate = eventDate,
            doorsTime = doors,
            startTime = start,
            imageUrl = dateColumn.attrAt("img", "src")?.let { runCatching { resolveUrl(baseUrl, it) }.getOrNull() },
            // No per-event page — the title links straight to the ticket shop — so every event points at
            // the listing and takes its identity from date plus slugified title. Both are needed: a
            // recurring format (Tanztee, AFTER WORK) reuses its title all season, and up to two events
            // share one date.
            sourceUrl = baseUrl,
            sourceId = EventSource.PETER_EDEL.dateTitleId(eventDate, title),
            ticketUrl = heading.selectFirst("a")?.absUrl("href")?.takeIf { it.isNotBlank() },
            pricePresale = parsePriceValue(ticketColumn?.textAt("h3")),
            priceBoxOffice = parseLabelledPrices(note).boxOffice,
            priceNote = note,
            soldOut =
                ticketColumn?.text()?.contains(SOLD_OUT_MARKER, ignoreCase = true) == true ||
                    cleanedTitle.soldOut,
            status = resolveStatus(rawTitle, ticketColumn),
            statusNote = bookingNote,
            promoters = promotersOf(info),
            artists = actsOf(title, subtitle, support, eventType)
        ).forChildrenIf(childrensShowPhrase(title, subtitle))
    }

    /**
     * The date from the box's own `DO | 20.08.` line plus the [year] of the heading above it;
     * `null` when either part is missing or day/month is not a real date.
     */
    private fun parseEventDate(
        dateColumn: Element,
        year: Int?
    ): LocalDate? {
        if (year == null) return null
        return parseNumericDate(dateColumn.textAt("h3").orEmpty(), year)
    }

    /**
     * The `<br>`-separated lines of the paragraph between the title and the description block: a support billing
     * ("Support: Sian Able"), a tour name or the format ("Lesung"), maybe after a booking note. Empty when absent, in
     * which case the first paragraph is the info line.
     */
    private fun subtitleLines(main: Element): List<String> =
        main
            .children()
            .takeWhile { !it.hasClass("text-block") }
            .firstOrNull { it.tagName() == "p" }
            ?.descriptionText()
            ?.lines()
            .orEmpty()

    /** The paragraph after the description block carrying times, prices and promoter. */
    private fun infoParagraph(main: Element): Element? =
        main
            .children()
            .dropWhile { !it.hasClass("text-block") }
            .firstOrNull { it.tagName() == "p" && INFO_LABEL.containsMatchIn(it.text()) }

    /**
     * The (doors, start) pair from the info line. A collapsed `Beginn & Einlass: 18:00 Uhr` (either
     * word order) sets both; otherwise each label is read alone and either may be absent. A
     * transposed pair is left as written and corrected at the persistence boundary.
     */
    private fun parseTimes(info: String): Pair<LocalTime?, LocalTime?> {
        COMBINED_TIME.find(info)?.let {
            val time = parseTime(it.groupValues[1])
            return time to time
        }
        return labelledClock(info, DOORS_LABELS) to labelledClock(info, START_LABELS)
    }

    /**
     * The third column's ticket statement, minus "Für mehr Infos hier klicken". Kept only when it
     * states a price — a cancelled event's column reads "Leider abgesagt!", a status, not a note.
     */
    private fun priceNote(ticketColumn: Element?): String? =
        ticketColumn
            ?.text()
            ?.replace(CALL_TO_ACTION, "")
            ?.trim()
            ?.takeIf { it.startsWith(TICKETS_LABEL, ignoreCase = true) }

    /** `POSTPONED` for a [POSTPONED_TITLE_MARKER], else the status the title or the ticket column states ([parseTitleStatus]), else `SCHEDULED`. */
    private fun resolveStatus(
        rawTitle: String,
        ticketColumn: Element?
    ): String =
        EventStatus.POSTPONED.name.takeIf { POSTPONED_TITLE_MARKER.containsMatchIn(rawTitle) }
            ?: parseTitleStatus(rawTitle)
            ?: ticketColumn?.text()?.let(::parseTitleStatus)
            ?: EventStatus.SCHEDULED.name

    private companion object {
        /** The Umbraco grid class wrapping exactly one event. */
        private const val EVENT_BOX_CLASS = "box-rc-dark-grey"

        /** Column positions in an event box: date + flyer, the event, the ticket panel. */
        private const val DATE_COLUMN = 0
        private const val MAIN_COLUMN = 1
        private const val TICKET_COLUMN = 2

        /** The four-digit year in a `AUGUST 2026` heading; the rows under it carry their own day and month. */
        private val HEADING_YEAR = Regex("""\b(20\d{2})\b""")

        /** How much of a spelled-out `SEPTEMBER` heading [parseGermanMonthAbbreviation] needs. */
        private const val GERMAN_MONTH_PREFIX = 3

        /** A label that identifies the info paragraph among the box's paragraphs. */
        private val INFO_LABEL = Regex("""Einlass|Beginn|Tickets""", RegexOption.IGNORE_CASE)

        /** `Beginn & Einlass: 18:00 Uhr` in either word order — one time for both. */
        private val COMBINED_TIME = Regex("""(?:Beginn|Einlass)\s*&\s*(?:Einlass|Beginn)\s*:\s*(\d{1,2}:\d{2})""", RegexOption.IGNORE_CASE)

        /**
         * The promoter in a `Präsentiert von: Loft Concerts` credit, up to the next `Tickets:` or
         * `Hinweis:` label or end of line — the credit sits before or after the ticket line depending on
         * the event, and once a festival note appended to it became a promoter of its own (#328).
         */
        private val PROMOTER = Regex("""(?:$PRESENTED_BY_WORDS)\s*:\s*(.+?)(?:\s*(?:Tickets|Hinweis)\s*:|$)""", RegexOption.IGNORE_CASE)

        /** Zero-width space, non-joiner, joiner and byte-order mark: `\s` matches none, so a trim keeps them. */
        private val ZERO_WIDTH = Regex("""[\u200B-\u200D\uFEFF]""")

        /** The ticket column's trailing call to action, dropped from the price note. */
        private val CALL_TO_ACTION = Regex("""\s*Für mehr Infos\s*hier klicken\s*:?\s*(?:Details)?\s*$""", RegexOption.IGNORE_CASE)

        /** The label a real ticket statement opens with, unlike the cancelled column's notice. */
        private const val TICKETS_LABEL = "Tickets"

        /** The `[Abgesagt!]` marker on a cancelled event's title, stripped from the stored title. */
        private val CANCELLED_TITLE_MARKER = Regex("""\s*\[\s*Abgesagt!?\s*]""", RegexOption.IGNORE_CASE)

        /**
         * The `[Achtung: Terminverschiebung!]` marker on the date a show left (event 13421). The new date is a box of its own, so
         * this row is `POSTPONED`; the marker is stripped from the stored title like the cancelled one.
         */
        private val POSTPONED_TITLE_MARKER = Regex("""\s*\[\s*(?:Achtung\s*:\s*)?Terminverschiebung!?\s*]""", RegexOption.IGNORE_CASE)

        /** The styles a dance café names before the word: `Indie & Wave Tanzcafé - mit DJ Iron Henning` (events 13421, 13422). */
        private val TANZCAFE_STYLE = Regex("""([\p{L}&/,\s-]+?)\s+Tanzcaf(?:é|e)(?!\p{L})""", RegexOption.IGNORE_CASE)

        /**
         * A subtitle line that is a note about the booking, not a subtitle: an extra date (`ZUSATZSHOW!`, `Zusatzshow am
         * 20.02.2027 - Tickets jetzt erhältlich!`), a move (`Terminverschiebung auf 29.11.2026!`, `Verschoben vom 08.12.2026
         * auf 24.02.2027`) or a notice (`Hinweis: Veranstaltung verschoben auf 24.02.2027!`). Leading `+` and `*` are decoration.
         */
        private val BOOKING_NOTE =
            Regex(
                """^[+*\s]*(?:zusatz(?:show|konzert|termin)\b|terminverschiebung|hinweis\s*:)|\b(?:verschoben|verlegt)""",
                RegexOption.IGNORE_CASE
            )

        /** A line that opens with a `+++ … +++` note, the subtitle after it: `+++ Zusatztermin … +++ Moderiert von Kai Suttner` (event 14768). */
        private val LEADING_NOTE_SPAN = Regex("""^(\+{3}.+?\+{3})\s*(.*)$""")

        /** The German sold-out word the ticket column shows instead of a price. */
        private const val SOLD_OUT_MARKER = "ausverkauft"

        /**
         * Formats this house names in its own words that the shared classifier misses: a talk show
         * is a staged show, silent-film nights are screenings, tea dance and after-work night are
         * parties. A talk (`Klubgespräch`) is a reading, and a sing-along (`Rudelsingen`) or a piano
         * recital is a concert. New jokes (`Rohe neue Scherze`) are comedy. Checked before
         * [inferUnmarkedTitleType], lowercase, first match wins.
         */
        private val VENUE_FORMAT_KEYWORDS: Map<String, String> =
            linkedMapOf(
                "talkshow" to EventType.SHOW.name,
                "stummfilm" to EventType.SCREENING.name,
                "tanztee" to EventType.PARTY.name,
                "tanzcafé" to EventType.PARTY.name,
                "after work" to EventType.PARTY.name,
                "gespräch" to EventType.READING.name,
                "singen" to EventType.CONCERT.name,
                "klavier" to EventType.CONCERT.name,
                "scherze" to EventType.COMEDY.name
            )

        /**
         * The blurb's words for a night the title leaves untyped, first match wins: jokes or a comedian, then a
         * book or a podcast on stage, then a dancefloor, then a Varieté or musical revue, then albums,
         * concerts or an orchestra. The revue goes before the concert because its blurb may name a
         * concert too. `show` is no cue: comedians and singers alike play "live shows" (#3324).
         */
        private val DESCRIPTION_CUES: Map<Regex, String> =
            linkedMapOf(
                Regex("""witze|komiker|comedy|kabarett|stand-?up""", RegexOption.IGNORE_CASE) to EventType.COMEDY.name,
                Regex("""lesung|(?<!\p{L})buch(?:es|s)?(?!\p{L})|podcast""", RegexOption.IGNORE_CASE) to EventType.READING.name,
                Regex("""party|dancefloor|tanzfläche""", RegexOption.IGNORE_CASE) to EventType.PARTY.name,
                Regex("""varieté|variete|musical""", RegexOption.IGNORE_CASE) to EventType.SHOW.name,
                Regex("""album|alben|konzert|concerts?|orchest(?:er|ra)|duett(?:e|s)?""", RegexOption.IGNORE_CASE) to EventType.CONCERT.name
            )

        /** A concert title's closing `- mit <names>`: `Klassische Adventsmatinée - mit Yannick Rafalimanana` (event 10095). */
        private val BILLED_WITH_TAIL = Regex("""\s[-–—]\s+[Mm]it\s+(\S.*)$""")

        /** A concert title's dash tail that ends in a tour: `Veljanov - Shanderilan Tour` (event 2010). */
        private val TOUR_TAIL = Regex("""\s[-–—]\s+\S.*tour$""", RegexOption.IGNORE_CASE)

        /** `tour` alone or inside a word, as in the subtitle `Die Aufnahmetour - Live in Berlin` (event 2013). */
        private val TOUR_WORD = Regex("tour", RegexOption.IGNORE_CASE)

        /** A quoted work in straight or German quotes: the subtitle `20 Jahre "Apologies to the Queen Mary"` (event 13807). */
        private val QUOTED_WORK = Regex(""""[^"]+"|„[^„“”"]+[“”"]""")

        /** The first dash with spaces around it, which separates the act from the rest of the title. */
        private val TITLE_DASH = Regex("""\s[-–—]\s""")

        private val WHITESPACE = Regex("""\s+""")

        /** A title head longer than this names a programme, not an act. */
        private const val MAX_ACT_WORDS = 5

        /**
         * The promoters a `Präsentiert von:` credit in the info line names ([PROMOTER]), split at its commas:
         * `LOFT CONCERTS, FluxFM & EINEN HAB ICH NOCH` (event 13807) to `LOFT CONCERTS` and `FluxFM & EINEN HAB ICH NOCH`.
         * A spaced `&` is left to the import's known-promoter split, because `Frack & Spitzenhöschen` is one show's name.
         * The venue's editor leaves a zero-width space before a comma, so those characters are dropped first.
         */
        fun promotersOf(info: String): List<String> =
            PROMOTER
                .find(info)
                ?.groupValues
                ?.get(1)
                ?.replace(ZERO_WIDTH, "")
                ?.split(',')
                ?.mapNotNull { it.trim().blankToNull() }
                .orEmpty()

        /**
         * The (booking note, subtitle) pair from the subtitle paragraph's [lines]: a [LEADING_NOTE_SPAN] or a [BOOKING_NOTE] line
         * goes to the note, the rest to the subtitle. Several of either are joined with a space; `null` for none.
         */
        fun bookingNoteAndSubtitle(lines: List<String>): Pair<String?, String?> {
            val notes = mutableListOf<String>()
            val rest = mutableListOf<String>()
            for (line in lines) {
                val span = LEADING_NOTE_SPAN.find(line)
                when {
                    span != null -> {
                        notes += span.groupValues[1]
                        rest += span.groupValues[2]
                    }

                    BOOKING_NOTE.containsMatchIn(line) -> {
                        notes += line
                    }

                    else -> {
                        rest += line
                    }
                }
            }
            return notes.joined() to rest.joined()
        }

        private fun List<String>.joined(): String? = mapNotNull { it.trim().blankToNull() }.joinToString(" ").blankToNull()

        /** The known genres among the styles before `Tanzcafé` ([TANZCAFE_STYLE]), or `null`. */
        fun danceCafeGenre(subtitle: String?): String? = knownGenresInStyleTail(subtitle?.let { TANZCAFE_STYLE.find(it) }?.groupValues?.get(1))

        /** The type from the title and subtitle, else a support billing, else the blurb; `OTHER` without any. */
        fun typeOf(
            title: String,
            subtitle: String?,
            hasSupport: Boolean,
            description: String?
        ): String =
            inferVenueFormatType(title, subtitle, VENUE_FORMAT_KEYWORDS).takeUnless { it == EventType.OTHER.name }
                ?: EventType.CONCERT.name.takeIf { hasSupport }
                ?: description?.let { text -> DESCRIPTION_CUES.entries.firstOrNull { (cue, _) -> cue.containsMatchIn(text) }?.value }
                ?: EventType.OTHER.name

        /**
         * The acts a support billing confirms, else the act before a quoted show (`FIL - "Lieder of the world"`),
         * else a [knownSoloPerformer] (`FIL - MIT NEUER SHOW`), else for a concert the [concertActNames].
         * A party's title names the night, so nothing confirms an act there.
         */
        fun actsOf(
            title: String,
            subtitle: String?,
            support: List<String>,
            eventType: String
        ): List<ScrapedArtist> =
            buildArtistList(title, support).ifEmpty {
                if (eventType == EventType.PARTY.name) {
                    emptyList()
                } else {
                    dashedQuotedShowActs(title).ifEmpty { knownSoloPerformer(title) }.ifEmpty {
                        if (eventType == EventType.CONCERT.name) concertActs(title, subtitle) else emptyList()
                    }
                }
            }

        private fun concertActs(
            title: String,
            subtitle: String?
        ): List<ScrapedArtist> =
            concertActNames(title, subtitle)
                .map { stripArtistSuffix(it, fromTitle = true) }
                .filterNot(::isNonArtistName)
                .map { ScrapedArtist(name = it, role = ArtistRole.HEADLINER, titleDerived = true) }

        /**
         * The names a concert bills without a support act: the names after a `- mit` tail, else the head before the dash
         * when the title or the subtitle names a tour, else the whole title when the subtitle quotes a work.
         * A head longer than [MAX_ACT_WORDS] words gives nothing.
         */
        private fun concertActNames(
            title: String,
            subtitle: String?
        ): List<String> {
            BILLED_WITH_TAIL.find(title)?.let { return splitSupportActs(it.groupValues[1]) }
            val head =
                when {
                    TOUR_TAIL.containsMatchIn(title) || subtitle.orEmpty().contains(TOUR_WORD) -> title.split(TITLE_DASH, limit = 2).first()
                    subtitle.orEmpty().contains(QUOTED_WORK) -> title
                    else -> return emptyList()
                }.trim()
            return listOf(head).filter { it.split(WHITESPACE).size <= MAX_ACT_WORDS }
        }
    }
}
