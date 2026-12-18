package de.norm.events.scraper.silentgreen

import de.norm.events.common.deshout
import de.norm.events.event.ArtistRole
import de.norm.events.event.EventType
import de.norm.events.scraper.AND_MORE_WORDS
import de.norm.events.scraper.PRESENTS_VERBS
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.billsTradeFairOrConference
import de.norm.events.scraper.buildArtistsForEventType
import de.norm.events.scraper.inferUnmarkedTitleType
import de.norm.events.scraper.isFestivalNightTitle
import de.norm.events.scraper.isNonArtistName
import de.norm.events.scraper.mapEventType
import de.norm.events.scraper.splitSupportActs

// Field mapping for silent green's vocabulary: category labels, the "… präsentiert" credit
// line, and the host prefixes in front of a billed act.

/**
 * The event type from the venue's category label(s): `Konzert`, `Ausstellung`, `Filmvorführung`,
 * `Panel, Lesung, Festival, Konzert`. The label is a comma-separated list of every format an
 * evening contains, and the venue's order is not the choice: the Pop-Kultur Festival is tagged
 * `Panel, Lesung, Festival, Konzert` and is a festival, the `Islands of Time` opening `Konzert,
 * Ausstellung` and is an exhibition with live sets. So the labels are ranked by
 * [CATEGORY_PRECEDENCE], which also keeps an exhibition or film title out of the artist table:
 * only a `CONCERT` mints headliners ([silentGreenArtists]). No category at all (the Sommerfest,
 * the label market) falls back to [inferUnmarkedTitleType], not the
 * concert-venue default: this house programmes exhibitions, talks and festivals as readily as
 * gigs.
 *
 * One night a festival bills under its name is not the festival: `CTM 2027: Eröffnungskonzert`, labelled `Festival,
 * Konzert`, is a concert, and `CTM 2027: Echoing`, labelled `Festival` alone, too ([isFestivalNightTitle]). Such a night
 * drops the `Festival` label and takes its next one. The festival linker joins it to its festival by the title. A title
 * labelled `Festival` alone, whose one page the calendar lists [onSeveralDays], is the festival itself: `transmediale
 * 2027: RFC 40 groundstates` on four days (events 19931 to 19934). An exhibition run inside a festival keeps its type.
 */
internal fun silentGreenEventType(
    categories: String?,
    title: String,
    onSeveralDays: Boolean = false
): String {
    val types = categories?.split(',')?.mapNotNull { mapEventType(it, SILENT_GREEN_CATEGORIES) }.orEmpty()
    val festivalItself = onSeveralDays && types.all { it == EventType.FESTIVAL.name }
    val festivalNight = EventType.FESTIVAL.name in types && !festivalItself && isFestivalNightTitle(title, festivalLabelled = true)
    return types
        .filterNot { festivalNight && it == EventType.FESTIVAL.name }
        .minByOrNull { CATEGORY_PRECEDENCE[it] ?: CATEGORY_PRECEDENCE.size }
        ?: if (festivalNight) EventType.CONCERT.name else inferUnmarkedTitleType(title)
}

/**
 * A guided tour of the building: no category, and a title that names a `Führung` or a `Rundgang`
 * (`Historische Führung`). EVENT_SCOPE.md §3.2 keeps it out (#2831). A word boundary keeps
 * `Aufführung` and `Einführung` in.
 */
internal fun isSilentGreenTour(
    categories: String?,
    title: String
): Boolean = categories.isNullOrBlank() && TOUR_TITLE.containsMatchIn(title)

/** `Führung`, `Führungen`, `Rundgang` as a word of its own. */
private val TOUR_TITLE = Regex("""\b(?:führung(?:en)?|rundgang)\b""", RegexOption.IGNORE_CASE)

/**
 * A conference: `Konferenz` the only category label, or a title or sub-line that names a fair or a
 * conference (`Berlin International Tea Conference`, `B2B-Forum`). EVENT_SCOPE.md §3.3 keeps it
 * out (#2833). A night that also carries a concert or a festival label stays.
 */
internal fun isSilentGreenConference(
    categories: String?,
    title: String,
    subLine: String?
): Boolean {
    val labels =
        categories
            ?.split(',')
            ?.map { it.trim().lowercase() }
            ?.filter { it.isNotBlank() }
            .orEmpty()
    return (labels.isNotEmpty() && labels.all { it == CONFERENCE_LABEL }) || billsTradeFairOrConference(title, subLine)
}

private const val CONFERENCE_LABEL = "konferenz"

/**
 * The promoters from the credit line under the title (`"silent green präsentiert"`, `"Berlin
 * Atonal & silent green präsentieren"`, `"silent green, Mansions and Millions & Puschen
 * präsentieren"`). Split on commas and ampersands only, never `and`/`und`: `Mansions and
 * Millions` is one label, and [de.norm.events.scraper.splitSupportActs] would cut it. Empty for
 * any other sub-line, which may be a genuine sub-title (`"Zukunft. Sicher. Gestalten."`) that
 * [silentGreenSubtitle] keeps.
 */
internal fun silentGreenPresenters(subLine: String?): List<String> =
    presenterNames(subLine)
        ?.split(PRESENTER_SEPARATOR)
        ?.map { it.trim() }
        ?.filter { it.isNotBlank() }
        .orEmpty()

/** The calendar's sub-line as a subtitle, or `null` when it is the [silentGreenPresenters] credit line. */
internal fun silentGreenSubtitle(subLine: String?): String? = subLine?.takeIf { presenterNames(it) == null }

/**
 * The billed acts as [ScrapedArtist] entries, via [buildArtistsForEventType], so only a `CONCERT`
 * turns its title into headliners; the title passes through [stripHostPrefix] first. An evening
 * runs in one hall, so the hall is the event's [room][de.norm.events.scraper.ScrapedEvent.room],
 * not a stage on each act. A blurb's `Mit:` line replaces these on the detail page ([silentGreenPerformers]).
 *
 * A `"<lead>: <one name>"` title that is left whole bills the lead only when the row's sub-line
 * names it too, and nobody otherwise: `"The I in the Mirror: Reflection"` is a programme, and nothing
 * in the title tells it from `"<act>: <work>"` (#3415).
 *
 * A festival's night, `"<festival> <year>: <programme>"`, bills its acts on the sub-line only, one or more per `<br>` line
 * ([subLines]): see [festivalNightActs] (#6840).
 */
internal fun silentGreenArtists(
    title: String,
    eventType: String,
    subLine: String? = null,
    subLines: List<String> = listOfNotNull(subLine)
): List<ScrapedArtist> {
    if (isFestivalYearNight(title)) {
        // A credit line names the presenters, not the acts.
        val credit = presenterNames(subLine ?: subLines.joinToString(" ")) != null
        return if (eventType == EventType.CONCERT.name && !credit) festivalNightActs(subLines) else emptyList()
    }
    val acts = stripHostPrefix(title)
    val lead =
        COLON_LEAD
            .find(acts)
            ?.groupValues
            ?.get(1)
            ?.trim()
    val billed =
        when {
            lead == null -> acts
            namesAgain(silentGreenSubtitle(subLine), lead) -> lead
            else -> return emptyList()
        }
    return buildArtistsForEventType(billed, subtitle = null, eventType = eventType)
}

/** Whether [text] contains [name] as a whole name, ignoring case. */
private fun namesAgain(
    text: String?,
    name: String
): Boolean =
    text != null &&
        Regex("""(?<![\p{L}\d])${Regex.escape(name)}(?![\p{L}\d])""", RegexOption.IGNORE_CASE).containsMatchIn(text)

/**
 * The players a house-series concert names on a blurb line that opens `Mit:` or `Mit dabei:` (`Mit: Simon Rose,
 * Lukas Akintaya … & Adam Pultz Melbye.`), each a headliner; empty without one (#3216). Only a line
 * that opens with the label counts, so `… mit dem Deutschen Filmorchester` in prose stays prose. The list ends at its
 * first sentence or its first `u.v.m.`, and a festival's `A · B · C u.v.m.` splits at each dot.
 * A label alone on its line takes the lines below it, up to the paragraph's end, one name each, less a `| Klavier` role (#6211).
 */
internal fun silentGreenPerformers(blurb: String?): List<ScrapedArtist> {
    val lines = blurb?.lines().orEmpty()
    val start = lines.indexOfFirst { PERFORMER_LINE.matches(it.trim()) || PERFORMER_LABEL.matches(it.trim()) }
    if (start < 0) return emptyList()
    val list =
        PERFORMER_LINE.find(lines[start].trim())?.groupValues?.get(1)
            ?: lines.drop(start + 1).takeWhile { it.isNotBlank() }.joinToString(" · ") { it.replace(ROLE_TAIL, "").trim() }
    return list
        .replace(BRACKETED, "")
        .replace(AND_MORE, "")
        .split(MIDDLE_DOT)
        .flatMap(::splitSupportActs)
        .filterNot { isNonArtistName(it) }
        .distinctBy { it.lowercase() }
        .map { ScrapedArtist(name = it) }
}

/**
 * The acts of a `<head> presents <album>` concert: the blurb's `Album <tail>` shows the head is the act and the tail its
 * record (`HAINBACH presents VIVE`, #4511). A `guests:` sub-line names its support. Empty for any other title.
 */
internal fun silentGreenAlbumHost(
    title: String,
    blurb: String?,
    subtitle: String?
): List<ScrapedArtist> {
    val (head, album) = HEAD_PRESENTS_TAIL.matchEntire(title.trim())?.destructured ?: return emptyList()
    val namesAlbum = Regex("""\balbum\s+${Regex.escape(album)}(?![\p{L}\d])""", RegexOption.IGNORE_CASE)
    if (blurb == null || !namesAlbum.containsMatchIn(blurb)) return emptyList()
    val guests =
        subtitle
            ?.let { GUESTS_LINE.matchEntire(it.trim()) }
            ?.groupValues
            ?.get(1)
            ?.let(::splitSupportActs)
            .orEmpty()
            .filterNot(::isNonArtistName)
            .map { ScrapedArtist(name = it, role = ArtistRole.SUPPORT) }
    return listOf(ScrapedArtist(name = deshout(head), role = ArtistRole.HEADLINER)) + guests
}

private val HEAD_PRESENTS_TAIL = Regex("""(.{2,60}?)\s+(?:$PRESENTS_VERBS)\s+(.+)""", RegexOption.IGNORE_CASE)

/** The sub-line under a title that names the guests: `guests: Aude Langlois & Felipe Vareschi`. */
private val GUESTS_LINE = Regex("""guests?\s*:\s*(.+)""", RegexOption.IGNORE_CASE)

/** A blurb line that is the label alone, `Mit:` or `Mit dabei:`, over one name per line. */
private val PERFORMER_LABEL = Regex("""Mit(?: dabei)?:""")

/** A ` | Gesang und Moderation` role after a name on a `Mit:` list. */
private val ROLE_TAIL = Regex("""\s*\|.*$""")

/** A blurb line that opens `Mit:` or `Mit dabei:`, capturing the names up to the first full stop before a new sentence. */
private val PERFORMER_LINE = Regex("""^Mit(?: dabei)?:\s*(.+?)(?:(?<=\p{L}{2})\.\s+\p{Lu}.*|\.?)$""")

/** The `u.v.m.` (and many more) that closes a list, and whatever follows it on the line: a festival's link sentence (#5669). */
private val AND_MORE = Regex("""\s*$AND_MORE_WORDS.*$""", RegexOption.IGNORE_CASE)

private val MIDDLE_DOT = Regex("""\s*·\s*""")

/** A bracketed aside after a name, such as an instrument, with the space before it. */
private val BRACKETED = Regex("""\s*\([^)]*\)""")

/**
 * Strips the label or series hosting a night from the front of its title. A spelled-out
 * `"<host> presents <acts>"` and the venue's own `"silent green pres. <programme>"` always lose
 * the host; an abbreviated `"<host> pres. <acts>"` by anyone else is left to
 * `headlinersFromTitle`, which reads the right side: `"hub pres. Doorman + Franco Franco"` is a
 * host and its programme, `"Burnt Friedman pres. Secret Rhythms"` an act and its project (#1581).
 * A bare `"<series>: <acts>"` colon is far weaker (`"The I in the Mirror: Reflection"` is a
 * title, see [silentGreenArtists]), so it is stripped only when the remainder still bills more than one act (`"Psychic
 * Liberation Night: Niloofar Asghary + Júlia Koffler"`, `"15 YEARS zweikommasieben: Anna Homler
 * + Steven Warwick + zweikommasieben DJs"`). An en dash sets a series off the same way (`"HALF LIGHT – Abul
 * Mogard, Marja de Sanctis, …"`), and a series the house names at the end is in [HOUSE_SERIES] (#2072). Only the derived
 * artist names are affected.
 */
private fun stripHostPrefix(title: String): String {
    val withoutHost =
        title
            .trim()
            .replaceFirst(PRESENTED_BY_PREFIX, "")
            .trim()
            .ifBlank { title.trim() }
    val named = withoutHost.replace(HOUSE_SERIES, "").trim().ifBlank { withoutHost }
    // A series in front of the acts, set off by a colon or an en dash, goes only when more than one act follows it.
    val withoutSeries = named.replaceFirst(SERIES_PREFIX, "").trim()
    return if (withoutSeries != named && CO_BILL_SEPARATOR.containsMatchIn(withoutSeries)) withoutSeries else named
}

/** The credit line's names, or `null` when [subLine] is not a "… präsentiert/präsentieren" line. */
private fun presenterNames(subLine: String?): String? =
    subLine
        ?.trim()
        ?.let { PRESENTER_LINE.find(it) }
        ?.groupValues
        ?.get(1)
        ?.takeIf { it.isNotBlank() }

/**
 * Category labels the shared table lacks: `Konferenz` has no nearer type than `OTHER`; the
 * spoken-word formats (`Panel`, `Vortrag`, `Artist-Talk`, `Buchpremiere`) map to `READING`, as
 * the Urania's do.
 */
private val SILENT_GREEN_CATEGORIES =
    mapOf(
        "installation" to EventType.EXHIBITION.name,
        "filmvorführung" to EventType.SCREENING.name,
        "artist-talk" to EventType.READING.name,
        "panel" to EventType.READING.name,
        "vortrag" to EventType.READING.name,
        "buchpremiere" to EventType.READING.name,
        "performance" to EventType.SHOW.name,
        "konferenz" to EventType.OTHER.name
    )

/**
 * How strongly a label claims the evening when several are tagged: a festival subsumes
 * everything; the non-musical formats next, since they must not be read as a lineup; `CONCERT`
 * last of the real formats, because nearly every evening here contains music; unranked labels
 * after all.
 */
private val CATEGORY_PRECEDENCE: Map<String, Int> =
    listOf(
        EventType.FESTIVAL,
        EventType.EXHIBITION,
        EventType.SCREENING,
        EventType.READING,
        EventType.SHOW,
        EventType.CONCERT,
        EventType.OTHER
    ).withIndex().associate { (index, type) -> type.name to index }

/** The venue's credit line, capturing the presenters in front of its "präsentiert"/"präsentieren" verb. */
private val PRESENTER_LINE = Regex("""^(.+?)\s+präsentier(?:t|en)$""", RegexOption.IGNORE_CASE)

/** Separates co-presenters. Comma and ampersand only — see [silentGreenPresenters]. */
private val PRESENTER_SEPARATOR = Regex("""\s*[,&]\s*""")

/** A `"<host> presents/präsentiert "` lead-in, or the venue presenting its own programme. */
private val PRESENTED_BY_PREFIX =
    Regex("""^(?:silent\s+green\s+pres\.|.{2,60}?\s+(?:$PRESENTS_VERBS))\s+""", RegexOption.IGNORE_CASE)

/** A `"<series>: "` lead-in — no colon or `+` inside it, so only the outermost one is taken. */
private val SERIES_PREFIX = Regex("""^[^:+,–—]{2,60}(?::|\s[–—])\s+""")

/**
 * The house's own series, billed beside the act: `"Reg Meuross – Sonic Morgue"`. A per-venue list, as
 * Klunkerkranich's duo names are, because nothing in the title tells a series from an act (#2072).
 */
private val HOUSE_SERIES = Regex("""\s*[–—]\s*sonic\s+morgue\s*$""", RegexOption.IGNORE_CASE)

/** A `"<lead>: "` that [stripHostPrefix] left in place, capturing the lead. */
private val COLON_LEAD = Regex("""^([^:+,–—]{2,60}):\s+\S""")

/** What separates co-billed acts here: a space-padded `+`, or a comma in a list after a series. */
private val CO_BILL_SEPARATOR = Regex("""\s\+\s|,\s""")
