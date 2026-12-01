package de.norm.events.scraper.gaertenderwelt

import de.norm.events.event.EventStatus
import de.norm.events.event.EventType
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.FOUR_DIGIT_CLOCK
import de.norm.events.scraper.classifyByGenreKeyword
import de.norm.events.scraper.cleanEventTitle
import de.norm.events.scraper.collapseExhibitionRuns
import de.norm.events.scraper.inferUnmarkedTitleType
import de.norm.events.scraper.mapEventType
import de.norm.events.scraper.parseClock
import de.norm.events.scraper.parseEventStatus
import de.norm.events.scraper.parseGermanDate
import de.norm.events.scraper.parseIsoDate
import de.norm.events.scraper.parseTime
import java.net.URI
import java.time.LocalDate
import java.time.LocalTime

// Field mapping shared by the Gärten der Welt scrapers: the park's category vocabulary and the
// breadth filter on it, the badges it writes into titles, the identity, date and start time read
// out of the detail URL, and an exhibition's run. Every case is asserted in GaertenDerWeltFieldMappingTest.

/**
 * The park's category labels, passed to [mapEventType][de.norm.events.scraper.mapEventType].
 * Every label is plural or compound where the shared table is singular ("Konzerte",
 * "Ausstellungen", "Open-Air Kino"), and the filter checkboxes spell them differently from the
 * listing ("Sport & Tanz" vs. "Sport/Tanz"), so both are covered. "Unser Tipp" is an editorial
 * highlight, not a format, and falls through to title-based inference.
 */
internal val GAERTEN_DER_WELT_CATEGORY_SYNONYMS: Map<String, String> =
    mapOf(
        "konzerte" to EventType.CONCERT.name,
        "bühne/theater" to EventType.SHOW.name,
        "buehne/theater" to EventType.SHOW.name,
        "open-air kino" to EventType.SCREENING.name,
        "ausstellungen" to EventType.EXHIBITION.name,
        "parkfeste" to EventType.FESTIVAL.name
    )

/** The park's games night, `Spieleabend` or `Spieletreff`: a [EventType.QUIZ] (EVENT_SCOPE.md §2, #2992). */
private val GAMES_NIGHT_PATTERN = Regex("""spiele(?:abend|treff|nacht)""", RegexOption.IGNORE_CASE)

/** An age-group party (`DIE MEGA Ü30 PARTY`): a DJ night the park files under "Konzerte". */
private val AGE_GROUP_PARTY_PATTERN = Regex("""(?<!\p{L})(?:ü|ue)\s?\d0\b.*\bparty\b""", RegexOption.IGNORE_CASE)

/** A teaser that names a classical programme: `Jährliches Klassik-Open-Air-Highlight mit großem Feuerwerk` (event 16278). */
internal val CLASSICAL_TEASER_PATTERN = Regex("""klassik""", RegexOption.IGNORE_CASE)

/** The genre of a row whose teaser names a classical programme, as the park spells it. */
internal const val CLASSICAL_GENRE = "Klassik"

/**
 * A row's event type: its [category] label, else the cues in its [title] and [teaser] ([gamesNightOrTitleType]). The park files
 * readings under "Bühne/Theater" too, so a reading, screening or exhibition cue in the title beats [EventType.SHOW]. An age-group
 * party filed as a concert is a [EventType.PARTY].
 */
internal fun gaertenDerWeltEventType(
    category: String?,
    title: String,
    teaser: String? = null
): String =
    when (val mapped = mapEventType(category, GAERTEN_DER_WELT_CATEGORY_SYNONYMS)) {
        null -> gamesNightOrTitleType(title, teaser)
        EventType.SHOW.name -> classifyByGenreKeyword(title) ?: mapped
        EventType.CONCERT.name -> if (AGE_GROUP_PARTY_PATTERN.containsMatchIn(title)) EventType.PARTY.name else mapped
        else -> mapped
    }

/**
 * The type an uncategorised row's [title] names: a games night, else the shared title cues. A row they leave [EventType.OTHER] is a
 * [EventType.CONCERT] when its [teaser] names a classical programme ([CLASSICAL_TEASER_PATTERN]).
 */
internal fun gamesNightOrTitleType(
    title: String,
    teaser: String? = null
): String {
    if (GAMES_NIGHT_PATTERN.containsMatchIn(title)) return EventType.QUIZ.name
    val type = inferUnmarkedTitleType(title)
    return if (type == EventType.OTHER.name && CLASSICAL_TEASER_PATTERN.containsMatchIn(teaser.orEmpty())) EventType.CONCERT.name else type
}

/**
 * The park-activity formats this importer leaves out, matched as substrings of the raw category
 * text so a row with several categories is excluded on any one. The breadth decision the source
 * inventory left open: `/events/veranstaltungen/` is the programme of a park, and of 41 upcoming
 * rows 28 were guided tours, craft workshops, yoga and qigong, environmental education and
 * drop-in handicraft afternoons, which would present Gärten der Welt as a tour operator. What
 * remains is what the park stages: Arena concerts, open-air cinema, park festivals, exhibitions
 * and the evening formats it files under no category. The house decides what kind of night it
 * is, the rule Bar jeder Vernunft set. A row with no category is kept: the park uses the empty
 * category for its games night and quiz show.
 */
private val PARK_ACTIVITY_PATTERN =
    Regex(
        """führung|fuehrung|workshop|sport|tanz|umweltbildung|infoveranstaltung|mitmachaktion""",
        RegexOption.IGNORE_CASE
    )

/**
 * Whether a row's raw [category] text is staged programme rather than a participation format
 * ([PARK_ACTIVITY_PATTERN]). A blank category is in scope.
 */
internal fun isProgrammeCategory(category: String?): Boolean = category.isNullOrBlank() || !PARK_ACTIVITY_PATTERN.containsMatchIn(category)

/**
 * A leading badge the park writes into the title, having no status field: `AUSGEBUCHT:` for
 * fully booked, `ABGESAGT:` for cancelled, `NEUER TERMIN!` for one already moved to the listed
 * date. Word-anchored to the title start, so an act whose name contains one of these is
 * untouched.
 */
private val TITLE_BADGE_PATTERN =
    Regex("""^\s*(ausgebucht|ausverkauft|abgesagt|verschoben|verlegt|neuer\s+termin)\b\s*[-–—:!.]*\s*""", RegexOption.IGNORE_CASE)

/** The badges that mean "no tickets left" rather than a change to the event's schedule. */
private val SOLD_OUT_BADGES = setOf("ausgebucht", "ausverkauft")

/** Reads the badge leading [title], lowercased, or `null` when it carries none. */
private fun titleBadge(title: String): String? =
    TITLE_BADGE_PATTERN
        .find(title)
        ?.groupValues
        ?.get(1)
        ?.lowercase()

/** Whether [title] is badged as fully booked, or carries a marker [cleanEventTitle] strips (#4031). */
internal fun isSoldOutTitle(title: String): Boolean = titleBadge(title) in SOLD_OUT_BADGES || cleanEventTitle(title).soldOut

/**
 * Reads the [EventStatus] a title badge announces, defaulting to [EventStatus.SCHEDULED]. A
 * sold-out badge is a flag, not a status ([parseEventStatus]), and `NEUER TERMIN!` announces a
 * move that has already happened, so neither changes the status.
 */
internal fun gaertenDerWeltStatus(title: String): String = titleBadge(title)?.let { parseEventStatus(it) } ?: EventStatus.SCHEDULED.name

/**
 * Strips the leading [TITLE_BADGE_PATTERN] and applies [cleanEventTitle], so the stored title
 * and the headliner derived from it is the act alone. A title that is nothing but a badge is
 * returned unchanged.
 */
internal fun cleanGaertenDerWeltTitle(title: String): String {
    val stripped = title.replaceFirst(TITLE_BADGE_PATTERN, "").trim().ifBlank { title.trim() }
    return cleanEventTitle(stripped).text.ifBlank { title.trim() }
}

/**
 * The date, start time and stable identity a detail URL carries in its path.
 *
 * @property date the day the event starts.
 * @property startTime the time it starts.
 * @property identity the `<stamp>/<slug>` pair the `sourceId` is built from.
 */
internal data class GaertenDerWeltEventPath(
    val date: LocalDate,
    val startTime: LocalTime?,
    val identity: String,
    /** The stamp-less `<slug>`: what the days of one exhibition share (#337). */
    val slug: String
)

/**
 * Reads date, start time and identity out of a detail URL such as
 * `…/events/veranstaltungen/detail/2026-08-15_1900/agnes-obel/`, or `null` when the path has no
 * stamp, leaving the caller the listing's German date. TYPO3's `events2` routes every event
 * under a `YYYY-MM-DD_HHmm` stamp from its own start, the most machine-readable date the source
 * publishes (ADR-007 §"Selector Strategy"): the listing's `08.08.2026` omits the time, the
 * detail page's `Samstag, 08.08.` the year, and a multi-day run renders as a range
 * (`01.09.2026 - 01.11.2026`).
 *
 * The slug alone is not the identity: the park reuses one slug across every date of a recurring
 * event (`fuehrung-durch-die-gaerten-der-welt` runs monthly). The exception is an exhibition, one
 * run under one slug ([gaertenDerWeltRunId]). A rescheduled event changes stamp and therefore
 * `sourceId`: the old row is cleaned up as stale, the correct outcome for a different date.
 *
 * A `0000` stamp is a run saved without a time, and the park is closed at midnight, so it gives no start time (event 11795).
 * The stamp stays in the identity.
 */
internal fun parseEventPath(sourceUrl: String): GaertenDerWeltEventPath? =
    EVENT_PATH_PATTERN.find(URI(sourceUrl).path)?.destructured?.let { (stamp, time, slug) ->
        parseIsoDate(stamp)?.let { date ->
            GaertenDerWeltEventPath(
                date = date,
                startTime =
                    parseTime(time, FOUR_DIGIT_CLOCK)?.takeUnless {
                        it == LocalTime.MIDNIGHT
                    },
                identity = "${stamp}_$time/$slug",
                slug = slug
            )
        }
    }

/** The `YYYY-MM-DD_HHmm/<slug>` tail of a detail URL, anchored to the end of the path. */
private val EVENT_PATH_PATTERN = Regex("""(\d{4}-\d{2}-\d{2})_(\d{4})/([^/]+)/?$""")

/**
 * The `sourceId` of an exhibition run: the slug without the stamp, which every open day shares.
 * The listing's date range and [collapseExhibitionRuns] both key on it, so either layout updates
 * one row (#337, #2655).
 */
internal fun gaertenDerWeltRunId(path: GaertenDerWeltEventPath): String = "${EventSource.GAERTEN_DER_WELT.sourceIdPrefix}${path.slug}"

/**
 * Reads a listing row's `.date` cell as a run (`01.09.2026 - 01.11.2026`), or `null` for a single
 * day (`08.08.2026`). A range whose end is not after its start is not a run either.
 */
internal fun parseDateRange(text: String?): ClosedRange<LocalDate>? =
    text?.let { DATE_RANGE_PATTERN.find(it) }?.destructured?.let { (from, to) ->
        val start = parseGermanDate(from)
        val end = parseGermanDate(to)
        if (start != null && end != null && end > start) start..end else null
    }

/** Two dotted dates joined by a hyphen or a dash, as the listing renders a run. */
private val DATE_RANGE_PATTERN = Regex("""(\d{1,2}\.\d{1,2}\.\d{4})\s*[-–—]\s*(\d{1,2}\.\d{1,2}\.\d{4})""")

/**
 * Reads the end of a listing row's `.time` range (`17.30 – 21 Uhr`, `10 - 11 Uhr`), or `null` for
 * a single clock (`09.00 Uhr`). The start is not read here: the href stamp carries it.
 */
internal fun parseEndClock(text: String?): LocalTime? =
    text?.let { TIME_RANGE_PATTERN.find(it) }?.destructured?.let { (hour, minute) -> parseClock("$hour:${minute.ifEmpty { "00" }}") }

/** A clock range in the park's spelling, a bare or dotted hour on each side of a hyphen or dash. */
private val TIME_RANGE_PATTERN = Regex("""\d{1,2}(?:[.:]\d{2})?\s*[-–—]\s*(\d{1,2})(?:[.:](\d{2}))?\s*Uhr""", RegexOption.IGNORE_CASE)
