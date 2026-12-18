package de.norm.events.scraper.urbanspree

import de.norm.events.event.EventStatus
import de.norm.events.event.EventType
import de.norm.events.scraper.DOORS_LABELS
import de.norm.events.scraper.START_LABELS
import de.norm.events.scraper.SUPPORT_LABELS
import de.norm.events.scraper.cleanEventTitle
import de.norm.events.scraper.isNonArtistName
import de.norm.events.scraper.labelledClock
import de.norm.events.scraper.parseEventStatus
import de.norm.events.scraper.parseGermanShortDate
import de.norm.events.scraper.parseTime
import java.time.LocalDate
import java.time.LocalTime

// Field mapping shared by the Urban Spree scrapers: the venue's category labels and the title
// cleanup both pages need. The venue writes its own name and city into almost every title
// ("Coilguns - Berlin - Urban Spree", "JUD | Urban Spree Berlin", "New Candys (IT Fuzz Club)
// live at Urban Spree Berlin") and prefixes a cancelled show with a marker ("CANCELLED - SOM -
// Berlin - Urban Spree"). Every case is asserted in UrbanSpreeFieldMappingTest.

/**
 * Urban Spree's category labels for [mapEventType][de.norm.events.scraper.mapEventType]: the
 * site pluralises every label ("Concerts", "Exhibitions") and files parts of its programme under
 * its own ("Live Streaming", "Art Fair"). "Workshops" is absent: the overview drops
 * those cards first (`isUrbanSpreeWorkshop`).
 */
internal val URBAN_SPREE_CATEGORY_SYNONYMS: Map<String, String> =
    mapOf(
        "concerts" to EventType.CONCERT.name,
        "events" to EventType.OTHER.name,
        "exhibitions" to EventType.EXHIBITION.name,
        "festivals" to EventType.FESTIVAL.name,
        "live streaming" to EventType.SCREENING.name,
        "art fair" to EventType.EXHIBITION.name
    )

/**
 * Percent-encodes the spaces MODX leaves in a media filename: posters are uploaded under their
 * original names ("FLUXO invites EBONY.jpeg"), and Jsoup's `absUrl` resolves the path verbatim,
 * which `URI.create` rejects. `null` for a null or blank input.
 */
internal fun normalizeAssetUrl(url: String?): String? = url?.takeIf { it.isNotBlank() }?.replace(" ", "%20")

/**
 * A leading status marker, the venue's only cancellation signal ("CANCELLED - SOM - Berlin -
 * Urban Spree"). Word-anchored to the title start with the marker captured, handed verbatim to
 * [parseEventStatus]; a band whose name contains one of these words is untouched. `SOLD OUT -`
 * leads a title the same way (#1841); it is no status, and [urbanSpreeSoldOut] reads it.
 */
private val STATUS_PREFIX_PATTERN =
    Regex(
        """^\s*(cancelled|canceled|abgesagt|postponed|verschoben|verlegt|relocated|sold\s+out|ausverkauft)\b\s*[-–—:!.]*\s*""",
        RegexOption.IGNORE_CASE
    )

/**
 * A venue/city token appended to titles: the venue's name, the city (optionally as a "Berlin
 * Show" billing), the RAW-Gelände, or a trailing redundant date ("LES SHIRLEY - BERLIN,
 * 15.09.2026").
 */
private const val PLACE_TOKEN = """(?:urban\s*spree|berlin(?:\s+show)?|raw[-\s]?gel(?:ä|ae)nde|\d{1,2}\.\d{1,2}\.\d{2,4})"""

/** One or more [PLACE_TOKEN]s run together by spaces, commas, dashes, pipes, bullets or an `@` ("Berlin Show @ Urban Spree"). */
private const val PLACE_RUN = """$PLACE_TOKEN(?:[\s,@|·•-]+$PLACE_TOKEN)*"""

/**
 * A trailing venue/city tail in the venue's two spellings: delimiter-introduced (`" - Urban Spree
 * - Berlin"`, `" | Urban Spree Berlin"`, `", BERLIN"`, `" @Urban Spree"`, `" • URBAN SPREE"`) and
 * the prose `" live at Urban Spree Berlin"`. The delimiter or `live at` is required, so "Isolation Berlin" is never
 * truncated: only "Isolation Berlin - Urban Spree" loses its tail, and the band survives the
 * second pass because a bare space does not open one. The venue's own name needs no delimiter, because no act ends
 * with it: `"GIRLWOMAN Urban Spree, Berlin"` is Girlwoman (event 19247).
 */
private val VENUE_TAIL_PATTERN =
    Regex(
        """\s*[-–—|,@•]+\s*(?:live\s+at\s+)?@?\s*$PLACE_RUN\s*[.,]?\s*$""" +
            """|\s+live\s+at\s+$PLACE_RUN\s*[.,]?\s*$""" +
            """|(?<=\S)\s+urban\s*spree(?:[\s,@|·•-]+$PLACE_TOKEN)*\s*[.,]?\s*$""",
        RegexOption.IGNORE_CASE
    )

/**
 * A support-billing note appended to a title, usually after a pipe (`"WISBORG Phantomschmerz
 * Tour - BERLIN | Special Guest: The Fright"`). The colon after the marker is required, so
 * `"JUD | Urban Spree Berlin"` is left to [VENUE_TAIL_PATTERN]; the separator is optional.
 */
private val BILLING_NOTE_PATTERN =
    Regex("""\s*[|/–—-]?\s*(?:$SUPPORT_LABELS)\s*:.*$""", RegexOption.IGNORE_CASE)

/**
 * Splits a title into the headline and the support note trailing it, returned verbatim for the
 * subtitle and for [buildArtistsForEventType][de.norm.events.scraper.buildArtistsForEventType],
 * which parses it with [extractSupportFromSubtitle][de.norm.events.scraper.extractSupportFromSubtitle].
 * Unchanged with a `null` note when there is none.
 */
internal fun splitUrbanSpreeBilling(title: String): Pair<String, String?> {
    val match = BILLING_NOTE_PATTERN.find(title)
    val headline = match?.let { title.substring(0, it.range.first).trim() }
    // A title that is *only* a billing note has no headliner to salvage — keep it whole.
    return if (match == null || headline.isNullOrBlank()) title to null else headline to match.value.trim()
}

/**
 * The [EventStatus] a title's leading marker announces, defaulting to [EventStatus.SCHEDULED].
 */
internal fun urbanSpreeStatus(title: String): String =
    STATUS_PREFIX_PATTERN
        .find(title)
        ?.let { parseEventStatus(it.groupValues[1]) }
        ?: EventStatus.SCHEDULED.name

/**
 * Whether the title leads with the venue's `SOLD OUT -` marker (`SOLD OUT - Otha`), or carries a
 * marker [cleanEventTitle] strips (#4031).
 */
internal fun urbanSpreeSoldOut(title: String): Boolean =
    STATUS_PREFIX_PATTERN
        .find(title)
        ?.groupValues
        ?.get(1)
        ?.let { SOLD_OUT_MARKER.matches(it) } == true || cleanEventTitle(title).soldOut

private val SOLD_OUT_MARKER = Regex("""sold\s+out|ausverkauft""", RegexOption.IGNORE_CASE)

/**
 * Strips the decorations to the billed act(s): the leading status marker ([urbanSpreeStatus])
 * and the trailing venue/city tail, then [cleanEventTitle]. The tail is stripped repeatedly
 * because the venue chains tokens ("Coilguns - Berlin - Urban Spree"), each pass guarded so a
 * title that is only decoration is returned unchanged.
 */
internal fun cleanUrbanSpreeTitle(title: String): String {
    var current = title.replaceFirst(STATUS_PREFIX_PATTERN, "").trim().ifBlank { title.trim() }
    while (true) {
        val stripped = current.replace(VENUE_TAIL_PATTERN, "").trim()
        if (stripped.isBlank() || stripped == current) break
        current = stripped
    }
    return cleanEventTitle(current).text.ifBlank { title.trim() }
}

/** A `Live Berlin` or `Live in Berlin` billing after the act: `DIAMONDSONYMYDICK LIVE BERLIN` (#3704). */
private val LIVE_IN_BERLIN_TAIL = Regex("""(?<=\S)\s+live\s+(?:in\s+)?berlin$""", RegexOption.IGNORE_CASE)

/** The longest lowercase word a [SHOW_NAME_TAIL] keeps without ceasing to be a show name. */
private const val SHOW_NAME_SMALL_WORD_LENGTH = 3

/**
 * A show name after a spaced dash: three words or more, the first capitalised, and every other
 * word capitalised or a lowercase word of [SHOW_NAME_SMALL_WORD_LENGTH] letters at most. The
 * short words cover the articles and particles of any language (`El Sueño de Dominar el Planeta se Renueva`).
 */
private val SHOW_NAME_TAIL = Regex("""^(.*\p{Ll}.*?)\s+[-–—]\s+(\p{Lu}\S*(?:\s+(?:\p{Lu}\S*|\p{Ll}{1,$SHOW_NAME_SMALL_WORD_LENGTH})){2,})$""")

/** A record's quoted title and the show that releases it: `“FRIBERTY I”-Releaseshow`. */
private val QUOTED_RECORD_RELEASE_TAIL = Regex("""(?<=\S)\s+[“„"][^”“"]+[”“"]-Releaseshow$""", RegexOption.IGNORE_CASE)

/**
 * A release occasion after a spaced dash: `PRIMATERRA - Album Release Celebration` (#6626), `… - Record Release Party`,
 * `… - Release Party`. The record word or `Party` is required, so a band named Release after a dash stays.
 */
private val RELEASE_OCCASION_TAIL =
    Regex("""(?<=\S)\s+[-–—]\s+(?:(?:album|ep|single|record|vinyl|tape)\s*-?\s*release\b|release\s*party\b).*$""", RegexOption.IGNORE_CASE)

/**
 * The act a title-billed [name] names, without the show the venue writes after it (#3704):
 * `Winona Riders - El Sueño de Dominar el Planeta se Renueva`, `DIAMONDSONYMYDICK LIVE BERLIN`,
 * `FRIBERTY “FRIBERTY I”-Releaseshow` and `PRIMATERRA - Album Release Celebration`.
 * A show name needs a head with a lowercase letter, so a shouted name with a dash (`DZ - DEATHRAY`) stays;
 * a release occasion is cut after any head.
 */
internal fun urbanSpreeActName(name: String): String {
    val withoutShow = SHOW_NAME_TAIL.matchEntire(name)?.groupValues?.get(1) ?: name
    return withoutShow
        .replace(RELEASE_OCCASION_TAIL, "")
        .replace(LIVE_IN_BERLIN_TAIL, "")
        .replace(QUOTED_RECORD_RELEASE_TAIL, "")
}

/**
 * The start both `data-dateStart` and the detail hero give a late club night (#1904). It is a
 * placeholder there, not a time, unless the prose says the same ("Doors open at 23:59").
 */
internal val URBAN_SPREE_LATE_PLACEHOLDER: LocalTime = LocalTime.of(23, 59)

/**
 * A `dd.mm.yy HH:MM` stamp, as a club night's description opens: `25.09.26 21:00 — LATE`.
 */
private val HEADER_DATE_TIME = Regex("""\b(\d{1,2}\.\d{1,2}\.\d{2})\s+(\d{1,2}:\d{2})\b""")

/** How far into the description the stamp is looked for: its opening line or two. */
private const val HEADER_SCAN_LENGTH = 120

/**
 * The start a description's opening stamp states, when the stamp names [eventDate]; `null`
 * otherwise. The date must match, because a blurb can quote another show's time.
 */
internal fun urbanSpreeHeaderStart(
    description: String?,
    eventDate: LocalDate
): LocalTime? {
    val stamp = HEADER_DATE_TIME.find(description?.take(HEADER_SCAN_LENGTH).orEmpty()) ?: return null
    val (date, time) = stamp.destructured
    val stampedDate = parseGermanShortDate(date)
    return if (stampedDate == eventDate) parseTime(time) else null
}

/**
 * How far into the description a doors and start pair is looked for. It is longer than
 * [HEADER_SCAN_LENGTH]: Tribute To Nothing's pair follows a 115-character billing line.
 */
private const val DOORS_SCAN_LENGTH = 200

/** A clock the label follows, as Otha's blurb prints it: `19.00 Doors`, `20:00 Uhr Beginn`. */
private fun clockBeforeLabel(labels: String) = Regex("""(?<!\d)(\d{1,2})[.:](\d{2})\s*(?:Uhr\s*)?(?:$labels)(?!\p{L})""", RegexOption.IGNORE_CASE)

private val CLOCK_BEFORE_DOORS = clockBeforeLabel("""doors|einlass""")
private val CLOCK_BEFORE_START = clockBeforeLabel("""start|beginn""")

private fun Regex.clockIn(text: String): LocalTime? = find(text)?.destructured?.let { (hour, minute) -> parseTime("$hour:$minute") }

/**
 * The doors and start times a description's opening line states (#2787), or `null`. The line comes
 * in two forms: label first (`Doors: 20:00 | Start: 21:00`) or clock first (`19.00 Doors 20:00
 * Start`). The clock-first form is tried first, because in it the label-first reading pairs `Doors`
 * with the start clock. The pair counts only when doors equals [heroStart] and start is later: a
 * line quoted for another show does not match this show's hero. A doors line without a start
 * (`Doors: 20H`) gives no pair.
 */
internal fun urbanSpreeDoorsAndStart(
    description: String?,
    heroStart: LocalTime?
): Pair<LocalTime, LocalTime>? {
    if (description == null || heroStart == null) return null
    val head = description.take(DOORS_SCAN_LENGTH)
    val clockFirstDoors = CLOCK_BEFORE_DOORS.clockIn(head)
    val (doors, start) =
        if (clockFirstDoors != null) {
            clockFirstDoors to CLOCK_BEFORE_START.clockIn(head)
        } else {
            labelledClock(head, DOORS_LABELS) to labelledClock(head, START_LABELS)
        }
    return if (start != null && doors == heroStart && heroStart < start) heroStart to start else null
}

/**
 * A description sentence that opens with `Featuring` and lists the night's acts (#2350): `…
 * Klubnacht. Featuring Bam Bam’s Boogie, Delta Division and N Ska, the programme unfolds …`. The
 * capital `F` after a sentence end is required, so `… featuring artists such as …` in a band's
 * biography is not read. The list ends at a full stop or at a comma before a lowercase word.
 */
private val FEATURING_SENTENCE = Regex("""(?:^|[.!?]\s+)Featuring\s+(.+?)(?=\.|,\s+\p{Ll}|$)""")

/** The separators of a `Featuring` list: a comma, or the `and` before its last act. */
private val FEATURING_LIST_SEPARATOR = Regex(""",\s+|\s+and\s+""")

/** The most words an act in a `Featuring` list may have; a longer item is a clause, not a name. */
private const val FEATURING_MAX_WORDS = 4

/**
 * The acts of a description's `Featuring A, B and C` sentence ([FEATURING_SENTENCE]), or none.
 * The list must name two acts or more, and each must open with a capital letter or a digit and
 * stay short. Otherwise the whole list is rejected: `Featuring 2 Berlin-based bands, exploring …`
 * describes the night and names nobody.
 */
internal fun urbanSpreeFeaturedActs(description: String?): List<String> {
    val list = description?.let { FEATURING_SENTENCE.find(it) }?.groupValues?.get(1) ?: return emptyList()
    val acts = list.split(FEATURING_LIST_SEPARATOR).map { it.trim() }
    val isLineUp = acts.all { act -> act.firstOrNull()?.let { it.isUpperCase() || it.isDigit() } == true && act.split(' ').size <= FEATURING_MAX_WORDS }
    return if (acts.size > 1 && isLineUp) acts.filterNot(::isNonArtistName).distinct() else emptyList()
}
