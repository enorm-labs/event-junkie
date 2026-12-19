package de.norm.events.scraper.insel

import de.norm.events.common.BERLIN
import de.norm.events.event.ArtistRole
import de.norm.events.event.EventType
import de.norm.events.scraper.COUNTRY_NAMES
import de.norm.events.scraper.DOORS_LABELS
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.FREE_ENTRY_PHRASE
import de.norm.events.scraper.LINE_UP_WORD
import de.norm.events.scraper.PRESENTS_WORDS
import de.norm.events.scraper.SCRAPER_JSON
import de.norm.events.scraper.START_LABELS
import de.norm.events.scraper.SUPPORT_LABELS
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.cleanEventTitle
import de.norm.events.scraper.dateTitleId
import de.norm.events.scraper.dropPastEvents
import de.norm.events.scraper.hasFreeEntryPhrase
import de.norm.events.scraper.headlinersFromTitle
import de.norm.events.scraper.inferConcertVenueType
import de.norm.events.scraper.isNonArtistName
import de.norm.events.scraper.labelledClock
import de.norm.events.scraper.labelledClockPattern
import de.norm.events.scraper.mapEventType
import de.norm.events.scraper.parseListing
import de.norm.events.scraper.parseOffsetToBerlin
import de.norm.events.scraper.readTreeOrNull
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.Jsoup
import tools.jackson.databind.JsonNode
import java.time.Clock
import java.time.LocalDate
import java.time.LocalTime

/**
 * Pure parser for Kulturhaus Insel Berlin's programme from a Gatsby static-query artefact
 * backed by DatoCMS. Unlike Zenner the events are not in the page's own `page-data.json` but
 * under `/page-data/sq/d/<queryHash>.json`; the hash is not guessable, so [InselWebsiteImporter]
 * reads the candidates from the page's `staticQueryHashes` and hands each here, and [scrape]
 * returns `null` for one that is not the events artefact.
 *
 * Each node carries a `name`, an offset-stamped `time`, a `wholeDay` flag, a `slug` and a DatoCMS
 * `coverImage`. The HTML `description` is on the event's own page (#5849): [InselWebsiteImporter]
 * reads it there and merges it in with [InselEventNode.withPage]. Three properties shape the parsing: the artefact holds the whole archive,
 * so past dates are dropped here; the CMS `eventType` field holds the venue's category (`Konzert`,
 * `Workshop`) on most events but the event's own name on the rest, so it types the event only when
 * it is a category word ([resolveEventType]); and `time` is the first time of the evening, the doors time where the
 * description bills both, so `Einlass:` / `Beginn:` win and `time` supplies the start only when
 * neither is written ([parseTimes]).
 *
 * The description is the venue's data sheet, mined for those times, the promoter, the support
 * billing and free entry. Its ticket link is identified by anchor text (`>> TICKETS GIBT ES HIER
 * <<`) rather than host, keeping the embedded YouTube and Bandcamp links out of
 * [ScrapedEvent.ticketUrl]. Those lines are dropped from the stored description
 * ([METADATA_LINE_PATTERNS]), also because the date among them is sometimes months off, which
 * is why the date is only taken from `time`.
 *
 * The title is trusted as the act: a concert house whose titles are usually the artist's name,
 * so `CONCERT` by default and the title minted as headliner. A programme concert names its players
 * on a `///WER: Interpreten:` line instead ([performers]), a metal night its bands in a `LINEUP:`
 * block ([lineupActs]), and either wins over the title. Two frames are unpacked first: `…
 * w/ <acts>` yields the acts after the marker, a `•`-separated title its first segment. A
 * trailing origin tag ("pinkpool (Bln)") is stripped from the act ([ORIGIN_TAG_PATTERN]) so it
 * resolves onto another venue's booking; the stored title keeps the venue's spelling. A closed
 * private function is imported as `OTHER` with no artists, so the calendar shows the venue shut.
 * A title that names a `Workshop` is a participation format and is dropped (EVENT_SCOPE.md §3.2).
 * Sold out is prose only, a `!!SOLD OUT!!` / `!!AUSVERKAUFT!!` prefix or an "AUSVERKAUFT" line, and the prefix is
 * stripped so it stays out of the `sourceId`. A night whose description bills `Konzert 1` and
 * `Konzert 2` blocks, each with its own times, is one event per show, sold out per show ([perShow]).
 *
 * A title framed `<acts> / <style> / <city>` bills only its acts; the style is the genre
 * ([styleCityTail]).
 *
 * The venue writes "+ support pinkpool" beside "Support: Alles Karo", so only a colon or a
 * line-leading `support` separates a billing from prose. A handful of titles are event names the
 * `CONCERT` default mints as artists (a club night, a themed programme, a city tail); none
 * carries a structural cue, so the default is kept.
 *
 * The description stays plain on purpose (#6023): its bold is layout, a sold-out notice (`**DIE SHOW IST BEREITS
 * AUSVERKAUFT!**`), an act's name on its own line (`**DEFIANCE (US)** — World Recognition Tour 2026`) and the ticket line.
 *
 * @see INSEL_LIMITATIONS for what the venue does not publish.
 * @see InselWebsiteImporter for the HTTP fetch orchestrator and the artefact discovery.
 * @see <a href="https://www.inselberlin.de/">Kulturhaus Insel Berlin</a>
 */
@Suppress("LongComment") // The venue's prose is its data sheet, and this block is how the parser mines it.
class InselApiScraper(
    /** Clock for the past-event cutoff. Defaults to the venue's own time zone; override in tests for determinism. */
    private val clock: Clock = Clock.system(BERLIN)
) {
    private val logger = KotlinLogging.logger {}

    /**
     * Parses every upcoming event from a static-query artefact alone, with no event page read.
     *
     * @param json the raw body of one `/page-data/sq/d/<hash>.json` artefact.
     * @param sourceUrl the page stored on every event.
     * @return upcoming [ScrapedEvent]s in listing order; empty when this is the events artefact
     * with nothing upcoming; `null` when it is a different static query, so the caller tries the
     * next candidate.
     */
    fun scrape(
        json: String,
        sourceUrl: String
    ): List<ScrapedEvent>? = listing(json)?.flatMap { event(it, sourceUrl) }?.let(::upcoming)

    /**
     * The artefact's entries from yesterday on, or `null` when it is a different query. The archive
     * goes back years, so the older ones are dropped before any event page is read; yesterday stays
     * for [upcoming]'s grace night.
     */
    internal fun listing(json: String): List<InselEventNode>? {
        val nodes = eventNodes(json) ?: return null
        val since = LocalDate.now(clock).minusDays(1)
        return nodes
            .parseListing(logger, "Insel event") { edge -> SCRAPER_JSON.treeToValue(edge.path("node"), InselEventNode::class.java) }
            .filterNot { node ->
                node.time
                    .parseOffsetToBerlin()
                    ?.toLocalDate()
                    ?.isBefore(since) == true
            }
    }

    /**
     * One entry as its events, whose [ScrapedEvent.sourceUrl] is [sourceUrl]: one per show of a
     * night that bills several ([perShow]), else one; empty when it is skipped.
     */
    internal fun event(
        node: InselEventNode,
        sourceUrl: String
    ): List<ScrapedEvent> = parseEvent(node, sourceUrl)

    /** [events] without the ones that are over. */
    fun upcoming(events: List<ScrapedEvent>): List<ScrapedEvent> =
        events.dropPastEvents(clock) { dropped ->
            logger.info { "Dropped $dropped past event(s) from the Insel archive" }
        }

    /**
     * The description and image from one event page's page-data, `result.data.datoCmsEvent`; null
     * when the body is not that page. A page with no text yields a null description.
     */
    internal fun eventPage(json: String): InselEventPage? {
        val root = SCRAPER_JSON.readTreeOrNull(json, logger) { "Failed to parse an Insel event page" } ?: return null
        val event = root.path("result").path("data").path(EVENT_PAGE_QUERY)
        if (!event.isObject || !event.has("name")) return null
        return SCRAPER_JSON.treeToValue(event, InselEventPage::class.java)
    }

    /**
     * The artefact's `data.allDatoCmsEvent.edges`, or `null` when this is a different query. A
     * sibling query publishes the same collection projected to a name, a time and a category, so
     * the array is accepted only once its first node carries a `name` and a `slug` or a `description`.
     */
    private fun eventNodes(json: String): JsonNode? {
        val root = SCRAPER_JSON.readTreeOrNull(json, logger) { "Failed to parse an Insel static-query artefact" } ?: return null
        val edges = root.path("data").path(EVENTS_QUERY).path("edges")
        if (!edges.isArray) return null
        return edges.takeIf { it.isEmpty || it.first().path("node").let { node -> node.has("name") && (node.has("slug") || node.has("description")) } }
    }

    private fun parseEvent(
        node: InselEventNode,
        sourceUrl: String
    ): List<ScrapedEvent> {
        val rawName = node.name.blankToNull()
        if (rawName == null) {
            logger.warn { "Insel event at '${node.time}' has no name, skipping" }
            return emptyList()
        }
        val cleanedTitle = cleanEventTitle(rawName.replace(SOLD_OUT_PREFIX, ""))
        val title = cleanedTitle.text
        if (WORKSHOP.containsMatchIn(title)) {
            logger.debug { "Skipping Insel event '$title': a workshop is a participation format" }
            return emptyList()
        }

        val start = node.time.parseOffsetToBerlin()
        if (start == null) {
            logger.warn { "Insel event '$title' has no parseable time '${node.time}', skipping" }
            return emptyList()
        }

        val lines = descriptionLines(node.description)
        val supportNames = supportActs(lines)
        val eventType = resolveEventType(title, node.eventType?.eventType)
        val eventDate = start.toLocalDate()
        val (doors, startTime) = parseTimes(lines, start.toLocalTime(), node.wholeDay)
        val styleCityTail = styleCityTail(title)
        val promoter = promoter(lines)
        val titleSoldOut = SOLD_OUT_PREFIX.containsMatchIn(rawName) || cleanedTitle.soldOut

        val event =
            ScrapedEvent(
                title = title,
                subtitle = supportLine(lines),
                description = prose(lines, title),
                eventType = eventType,
                genre = styleCityTail?.second,
                eventDate = eventDate,
                doorsTime = doors,
                startTime = startTime,
                imageUrl =
                    (node.image ?: node.coverImage)
                        ?.fluid
                        ?.src
                        .blankToNull()
                        ?.takeIf { it.startsWith("http") },
                sourceUrl = sourceUrl,
                sourceId = EventSource.INSEL.dateTitleId(eventDate, title),
                ticketUrl = ticketUrl(node.description),
                free = lines.any(::hasFreeEntryPhrase),
                soldOut = titleSoldOut || lines.any { SOLD_OUT_LINE_PATTERN.containsMatchIn(it) },
                promoters = listOfNotNull(promoter),
                artists =
                    buildArtists(
                        withoutPromoterSeries(styleCityTail?.first ?: title, promoter),
                        performers(lines),
                        lineupActs(lines, title),
                        supportNames,
                        eventType
                    )
            )
        return if (node.wholeDay) listOf(event) else event.perShow(lines, titleSoldOut)
    }

    /**
     * Doors and start: the description's `Einlass` and `Beginn` win, in the `19.00 Uhr` or `19 Uhr`
     * spelling; otherwise [fallbackStart], the wall-clock time of `time`, is the start. An all-day
     * entry gets none.
     */
    private fun parseTimes(
        lines: List<String>,
        fallbackStart: LocalTime,
        wholeDay: Boolean
    ): Pair<LocalTime?, LocalTime?> {
        if (wholeDay) return null to null
        val doors = lines.firstNotNullOfOrNull { labelledClock(it, DOORS_LABELS) }
        val start = lines.firstNotNullOfOrNull { labelledClock(it, START_LABELS) }
        return doors to (start ?: fallbackStart.takeIf { doors == null })
    }

    /**
     * The lineup by resolved type: a concert's [performers] line, else its [lineupActs] block, else
     * its title, is the act; a closed function or a poetry slam bills no performer this parser can trust.
     */
    private fun buildArtists(
        title: String,
        performerNames: List<String>,
        lineup: List<ScrapedArtist>,
        supportNames: List<String>,
        eventType: String
    ): List<ScrapedArtist> {
        if (eventType != EventType.CONCERT.name) return emptyList()
        val supportActs =
            supportNames
                .map(::stripOriginTag)
                .filterNot { isNonArtistName(it) }
                .map { ScrapedArtist(name = it, role = ArtistRole.SUPPORT) }
        val performers =
            performerNames
                .filterNot { isNonArtistName(it) }
                .distinctBy { it.lowercase() }
                .map { ScrapedArtist(name = it, role = ArtistRole.HEADLINER) }
        return performers.ifEmpty { lineup }.ifEmpty { headliners(title) } + supportActs
    }

    /**
     * The headliners of a concert title, after unpacking the `•`-separated frame whose first segment
     * is the act; origin tags stripped, non-artists dropped. The `… w/ <acts>` frame now lives in the
     * shared [headlinersFromTitle] and is requested with `unpackWithFrame`, opt-in because `w/` joins
     * collaborators at some venues; Insel's `w/` titles always name the night first. The bullet split
     * runs first: `w/` never appears after a bullet in this feed. A night named before a dash bills what follows its `with`:
     * `Fire On The Island - Grateful Nights with Barko Waltz and Blueroomess` (event 12704).
     */
    private fun headliners(title: String): List<ScrapedArtist> =
        headlinersFromTitle(title.substringBefore(BULLET_SEPARATOR).trim().replaceFirst(DASHED_NIGHT_WITH, ""), unpackWithFrame = true)
            .map { it.copy(name = stripOriginTag(it.name)) }
            .filterNot { isNonArtistName(it.name) }
            .distinctBy { it.name.lowercase() }

    /** A closed function first, then the CMS category, then the title: a name copied into the category field maps to nothing. */
    private fun resolveEventType(
        title: String,
        cmsType: String?
    ): String =
        if (isClosedFunction(title, cmsType)) {
            EventType.OTHER.name
        } else {
            mapEventType(cmsType) ?: inferConcertVenueType(title)
        }

    private companion object {
        /** The DatoCMS GraphQL collection holding the programme. */
        const val EVENTS_QUERY = "allDatoCmsEvent"

        /** The DatoCMS GraphQL record holding one event on its own page. */
        const val EVENT_PAGE_QUERY = "datoCmsEvent"

        /** The `•` the venue separates a title's act, city and format with. */
        const val BULLET_SEPARATOR = '•'

        val DASHED_NIGHT_WITH = Regex("""^.+?\s[-–—]\s.+?\swith\s+""", RegexOption.IGNORE_CASE)

        /** A title that names a workshop: `My First Groove - Schlagzeug Workshop für Kinder` (event 16041), EVENT_SCOPE.md §3.2. */
        val WORKSHOP = Regex("""workshop""", RegexOption.IGNORE_CASE)

        /**
         * [title] after its first `: ` when it opens with the credited [promoter]: `All Rooms SOMMERINSEL: Olli Schulz & Band`
         * under `All Rooms prs.` bills `Olli Schulz` (#6403). Any other title is returned whole, so an uncredited series
         * prefix stays in the act.
         */
        fun withoutPromoterSeries(
            title: String,
            promoter: String?
        ): String {
            if (promoter == null) return title
            val series = Regex("""^${Regex.escape(promoter.trim())}(?![\p{L}\p{N}]).*?:\s+""", RegexOption.IGNORE_CASE)
            return title.replaceFirst(series, "").ifBlank { title }
        }
    }
}

/**
 * Splits a `<acts> / <style> / <city>` title into its acts and its style:
 * `HKSPK (DE) + ALKHEMIA (FR) / Black & Doom Metal / Berlin`. Only a place in the last of three or
 * more segments marks the frame, so an `A / B` co-bill stays two acts. Null for any other title.
 */
private fun styleCityTail(title: String): Pair<String, String>? {
    val segments = title.split(SPACED_SLASH).map { it.trim() }
    val framed =
        segments.size >= MIN_STYLE_CITY_SEGMENTS &&
            segments.none { it.isBlank() } &&
            PLACE_PATTERN.matches(segments.last())
    return if (framed) segments.first() to segments.subList(1, segments.lastIndex).joinToString(" / ") else null
}

/** Acts, style and place: the fewest segments of a [styleCityTail] title. */
private const val MIN_STYLE_CITY_SEGMENTS = 3

/** The space-padded `/` between a title's segments; the bare `/` of `w/` does not match. */
private val SPACED_SLASH = Regex("""\s+/\s+""")

/** A whole segment that names a country or a city. */
private val PLACE_PATTERN = Regex("(?:$COUNTRY_NAMES)", RegexOption.IGNORE_CASE)

/** Lines longer than this are prose, not a one-line billing or metadata label. */
internal const val MAX_METADATA_LINE = 80

/** How far into the description a promoter credit is looked for; the venue puts it first or just after the date. */
private const val PROMOTER_LINE_LIMIT = 3

/**
 * The description's prose minus the lines stored in dedicated fields, including the bare act line
 * most announcements repeat from the title, also when the venue misspells it by a letter or two: `Dubinksi (UK)` (event 20030).
 * A closing list of the tour's dates goes with a heading that names the tour, `ROB LYNCH – Live 2027` over
 * `05.04. Langenberg, KGB` and the rest (event 20028); one or two dated lines stay, as they may be the night's own.
 */
private fun prose(
    lines: List<String>,
    title: String
): String? =
    lines
        .filterNot { line -> line.length <= MAX_METADATA_LINE && METADATA_LINE_PATTERNS.any { it.containsMatchIn(line) } }
        .filterNot { line -> stripOriginTag(line).equals(stripOriginTag(title), ignoreCase = true) }
        .let { kept -> if (kept.firstOrNull()?.let { misspelledActLine(it, title) } == true) kept.drop(1) else kept }
        .let(::withoutTourDates)
        .joinToString("\n")
        .blankToNull()

/** The support-billing line, kept verbatim as the event's subtitle. */
private fun supportLine(lines: List<String>): String? = lines.firstOrNull { it.length <= MAX_METADATA_LINE && SUPPORT_PATTERN.containsMatchIn(it) }?.trim()

/** The acts billed after a `Support:` / `+ support` marker, in listing order. */
private fun supportActs(lines: List<String>): List<String> =
    supportLine(lines)
        ?.let { SUPPORT_PATTERN.find(it)?.groupValues?.get(1) }
        ?.let { tail -> tail.split(SUPPORT_SEPARATOR).map { it.trim() }.filter { it.isNotBlank() } }
        .orEmpty()

/**
 * The players a programme concert names on its `///WER: Interpreten:` line, billed in place of the
 * title, which names the programme. A bracket lists an ensemble's members and instruments, so it
 * is dropped and the ensemble billed (#3216).
 */
private fun performers(lines: List<String>): List<String> =
    lines
        .firstNotNullOfOrNull { PERFORMER_LINE.find(it)?.groupValues?.get(1) }
        ?.replace(BRACKETED, "")
        ?.split(PERFORMER_SEPARATOR)
        ?.map { it.trim().removeSuffix(".").trim() }
        ?.filter { it.isNotBlank() }
        .orEmpty()

/**
 * The bands of a `LINEUP:` block, one per line with a `(style - country)` aside, up to the first
 * line that is not a band (`ABOUT THE BANDS:`). The title names the headliners, so a band it does
 * not name is billed as support (event 4649).
 */
private fun lineupActs(
    lines: List<String>,
    title: String
): List<ScrapedArtist> {
    val start = lines.indexOfFirst { LINEUP_LABEL.matches(it) }
    if (start < 0) return emptyList()
    return lines
        .drop(start + 1)
        .takeWhile { it.length <= MAX_METADATA_LINE && ':' !in it }
        .map { it.replace(BRACKETED, "").trim() }
        .filter { it.isNotBlank() && !isNonArtistName(it) }
        .map { name ->
            val role = if (title.contains(name, ignoreCase = true)) ArtistRole.HEADLINER else ArtistRole.SUPPORT
            ScrapedArtist(name = name, role = role)
        }
}

/** A line that is only the `LINEUP:` label; the colon keeps a `THE LINEUP` prose heading out. */
private val LINEUP_LABEL = Regex("""^\W*$LINE_UP_WORD\s*:\s*$""", RegexOption.IGNORE_CASE)

/** The venue's `///WER: Interpreten: …` data-sheet line, capturing the names after the label. */
private val PERFORMER_LINE = Regex("""^/*\s*WER\s*:\s*Interpret\S*\s*:\s*(.+)$""", RegexOption.IGNORE_CASE)

/** A bracketed aside after a name, with the space before it. */
private val BRACKETED = Regex("""\s*\([^)]*\)""")

/** What separates the names on a [PERFORMER_LINE]. */
private val PERFORMER_SEPARATOR = Regex("""[;,]""")

/** The promoter behind an `ATOK prs.` / `… präsentiert:` credit, from the description's opening lines. */
private fun promoter(lines: List<String>): String? =
    lines
        .take(PROMOTER_LINE_LIMIT)
        .firstNotNullOfOrNull { PROMOTER_PATTERN.find(it)?.groupValues?.get(1) }
        ?.blankToNull()

/**
 * Splits an HTML description into trimmed, non-blank lines. The CMS holds whatever the venue
 * pasted, Facebook's `<div class="xdj266r …">` soup or plain `<p>`/`<br>`, so block and break tags
 * become line breaks first. Line by line is what tells "Einlass 19.00 Uhr" from the prose.
 */
private fun descriptionLines(html: String?): List<String> {
    val source = html.blankToNull() ?: return emptyList()
    return Jsoup
        .parse(source.replace(BLOCK_END_PATTERN, "\n"))
        .wholeText()
        .split('\n')
        .map { it.trim() }
        .filter { it.isNotBlank() }
}

/** The tags that end a line in the venue's pasted HTML: an explicit break, or the close of any block element. */
private val BLOCK_END_PATTERN = Regex("""<br\b[^>]*>|</(?:p|div|h[1-6]|li)>""", RegexOption.IGNORE_CASE)

/** The `!!SOLD OUT!!` or `!!AUSVERKAUFT!!` prefix the venue puts in front of a sold-out show's name. */
private val SOLD_OUT_PREFIX = Regex("""^\s*!*\s*(?:sold\s*out|ausverkauft)\s*!*\s*""", RegexOption.IGNORE_CASE)

/** The venue's German sold-out notice, written as its own description line. */
internal val SOLD_OUT_LINE_PATTERN = Regex("""\bausverkauft\b""", RegexOption.IGNORE_CASE)

/**
 * The support billing and the acts after it: `Support: Alles Karo`, `+ support: Karwendel`, the
 * run-together `Marlin BeachSupport: Mellow Ma`. The colon is required: a bare `support`
 * mid-prose is too common.
 */
private val SUPPORT_PATTERN = Regex("""\+?\s*(?:$SUPPORT_LABELS)\s*:\s*(.+)$""", RegexOption.IGNORE_CASE)

/** Separators inside a support billing, the middle dot among them: `Support: Don't Drop The Sword · Solar System` (event 17392). */
private val SUPPORT_SEPARATOR = Regex("""\s*[,+&·]\s*|\s+und\s+""", RegexOption.IGNORE_CASE)

/**
 * The promoter credit opening a description: `ATOK prs.`, `All Rooms prs.`, `Kunst&Krawall
 * prs.`, `Das forgotten female* composers e.V. präsentiert:`. Captured non-greedily within one
 * line, so `Kulturalarm prs.Sameen Qasim` yields just the promoter.
 */
private val PROMOTER_PATTERN =
    Regex("""^(.{2,60}?)\s*(?:$PRESENTS_WORDS)\s*:?(?:\s|$)""", RegexOption.IGNORE_CASE)

/**
 * A trailing provenance tag on an act, a two-or-three-letter country code or the venue's `(Bln)`
 * for Berlin; leaving it on would keep "Internal Bleeding (US)" from resolving to another
 * venue's "Internal Bleeding". Anchored to the end and limited to short letter-only tags, so
 * "Sickboyrari (Black Kray)" survives.
 */
private val ORIGIN_TAG_PATTERN = Regex("""\s*\(\s*(?:\p{L}{2,3}|Bln)\s*\)\s*$""", RegexOption.IGNORE_CASE)

/** Strips a trailing [ORIGIN_TAG_PATTERN], keeping the input when stripping would leave nothing. */
private fun stripOriginTag(name: String): String {
    val stripped = name.replace(ORIGIN_TAG_PATTERN, "").trim()
    return stripped.ifBlank { name.trim() }
}

/** The German phrases the venue uses for a day booked as a private function, when its garden is closed to the public. */
private val CLOSED_FUNCTION_PATTERN =
    Regex("""geschlossene\s+(?:gesellschaft|veranstaltung)|firmen-?event""", RegexOption.IGNORE_CASE)

/**
 * True when this entry marks a day closed for a private function, checked against both the title
 * and the CMS `eventType` field.
 */
private fun isClosedFunction(
    title: String,
    cmsType: String?
): Boolean = CLOSED_FUNCTION_PATTERN.containsMatchIn(title) || cmsType?.let { CLOSED_FUNCTION_PATTERN.containsMatchIn(it) } == true

/** `13.04.2027`, `Di., 13.04.27`, `Dienstag 13.04.`: an optional weekday, then the date, and nothing after it. */
private val BARE_DATE_LINE =
    Regex(
        """^(?:(?:Mo|Di|Mi|Do|Fr|Sa|So|Montag|Dienstag|Mittwoch|Donnerstag|Freitag|Samstag|Sonntag)\.?,?\s*)?\d{1,2}\.\d{1,2}\.(?:\d{4}|\d{2})?$""",
        RegexOption.IGNORE_CASE
    )

/**
 * Description lines stored in a dedicated field: the promoter credit, the doors and start times,
 * the free-entry notice, the support billing, the ticket call to action, and the German
 * weekday-and-date line, which is occasionally stale by months. A line that is a date and nothing
 * else goes too (#6269); a tour-date line names a place after the date and stays.
 */
private val METADATA_LINE_PATTERNS =
    listOf(
        PROMOTER_PATTERN,
        labelledClockPattern(DOORS_LABELS),
        labelledClockPattern(START_LABELS),
        FREE_ENTRY_PHRASE,
        SUPPORT_PATTERN,
        Regex("""\bticket""", RegexOption.IGNORE_CASE),
        Regex("""^(?:Montag|Dienstag|Mittwoch|Donnerstag|Freitag|Samstag|Sonntag)\s+\d""", RegexOption.IGNORE_CASE),
        BARE_DATE_LINE
    )

/**
 * The ticket link, identified by anchor text (`>> TICKETS GIBT ES HIER <<`, `🎟️ TICKETS IM
 * VORVERKAUF 🎟️`) rather than host, since the venue sells through a different shop nearly every
 * time (Eventim, DICE, Eventbrite, Tickettailor, rausgegangen, a record shop). The embedded
 * YouTube and Bandcamp links render as bare URLs.
 */
private fun ticketUrl(html: String?): String? {
    val source = html.blankToNull() ?: return null
    return Jsoup
        .parse(source)
        .select("a[href]")
        .firstOrNull { it.text().contains("ticket", ignoreCase = true) }
        ?.attr("href")
        ?.trim()
        ?.takeIf { it.startsWith("http") }
}

/**
 * One event in `allDatoCmsEvent.edges[].node`, mapped by Jackson; only the populated fields,
 * every one nullable, validated in [InselApiScraper].
 */
internal data class InselEventNode(
    val name: String? = null,
    /** The CMS slug, the tail of the event page's path after its `dd-MM-yyyy-` date. */
    val slug: String? = null,
    /** ISO 8601 datetime with the venue's own UTC offset, e.g. `2026-08-09T16:00:00+02:00`. */
    val time: String? = null,
    /** True for an all-day entry, which carries no meaningful clock time. */
    val wholeDay: Boolean = false,
    /** HTML blurb pasted from the venue's own announcement; the data sheet this parser mines. */
    val description: String? = null,
    /** The venue's category, such as `Konzert`; on some events the event's own name instead. */
    val eventType: InselEventTypeNode? = null,
    val image: InselImage? = null,
    /** The listing's poster, which replaced `image` there. */
    val coverImage: InselImage? = null
) {
    /** This entry with the description and image its event page carries. */
    fun withPage(page: InselEventPage): InselEventNode = copy(description = page.description, image = page.image ?: image)
}

/** `result.data.datoCmsEvent` of one event page: the fields the listing no longer carries. */
internal data class InselEventPage(
    val description: String? = null,
    val image: InselImage? = null
)

internal data class InselEventTypeNode(
    val eventType: String? = null
)

/** The DatoCMS image reference; only the CDN [InselImageFluid.src] is used. */
internal data class InselImage(
    val fluid: InselImageFluid? = null
)

internal data class InselImageFluid(
    /** Absolute DatoCMS CDN URL of the poster image. */
    val src: String? = null
)
