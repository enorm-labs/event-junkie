package de.norm.events.scraper.berghain

import de.norm.events.event.EventType
import de.norm.events.scraper.B2B_SEPARATOR
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.PRESENTS_VERBS
import de.norm.events.scraper.SlotPart
import de.norm.events.scraper.b2bParts
import de.norm.events.scraper.firstUnpaired
import de.norm.events.scraper.isNonArtistName
import de.norm.events.scraper.mapText
import de.norm.events.scraper.stripLineupBracket

/**
 * Maps a Berghain floor label to its signature music genre.
 *
 * The site exposes **no** structured genre field — genre words appear only in the editorial
 * prose, attached to an individual artist rather than the night (one act "modernen Techno",
 * the next an "Acid-House-Jam"), so nothing can be reliably *extracted*. Each room does have a
 * settled programming identity, which makes the floor a useful genre **default** for filtering:
 * - **Berghain** (the main hall) → Techno
 * - **Panorama Bar** → House
 * - **Säule** (the small experimental room) → Experimental
 *
 * A curated stereotype, not ground truth: a line-up can diverge from its room's usual sound
 * (an Acid House bill in the Berghain hall does happen). Floors without one settled genre — the
 * Halle event hall and the Kantine am Berghain concert hall, both varied — yield `null`.
 *
 * The `Kantine` check comes first because "Kantine am Berghain" contains "Berghain" and must
 * not be mis-mapped to Techno.
 */
private fun floorToGenre(floor: String): String? {
    val label = floor.trim()
    return when {
        label.contains("Kantine", ignoreCase = true) -> null
        label.contains("Panorama Bar", ignoreCase = true) -> "House"
        label.contains("Säule", ignoreCase = true) -> "Experimental"
        label.contains("Berghain", ignoreCase = true) -> "Techno"
        else -> null
    }
}

/**
 * An event's genre from the floor(s) it runs on, or `null` when none maps to a settled genre.
 * Distinct floor genres are joined in listing order, so a night across the main hall and
 * Panorama Bar reads "Techno, House".
 *
 * @see floorToGenre for the per-floor mapping and its stereotype caveat.
 */
internal fun floorsToGenre(floors: List<String>): String? =
    floors
        .mapNotNull(::floorToGenre)
        .distinct()
        .joinToString(", ")
        .takeIf { it.isNotBlank() }

/**
 * Types an event from its floor label(s): the Kantine am Berghain concert hall lists live
 * [CONCERT][EventType.CONCERT]s; the Berghain building floors (Berghain, Panorama Bar, Säule,
 * Halle) host club [PARTY][EventType.PARTY] nights. `null` without a floor, letting the
 * persistence boundary apply the `OTHER` default. The programme page retypes a night by its `Live` markers.
 */
internal fun floorsToEventType(floors: List<String>): String? =
    when {
        isKantine(floors) -> EventType.CONCERT.name
        floors.isNotEmpty() -> EventType.PARTY.name
        else -> null
    }

private fun isKantine(floors: List<String>): Boolean = floors.any { it.contains(KANTINE_MARKER, ignoreCase = true) }

/**
 * The `sourceId` prefix of the Kantine am Berghain source. Each source has its own prefix (ADR-043), and the
 * Kantine rows take this one, as the club's floors take [EventSource.BERGHAIN]'s.
 */
internal const val KANTINE_SOURCE_ID_PREFIX = "kantine_am_berghain:"

/**
 * An event's `sourceId`, from the floor it runs on. A night in the Kantine belongs to the Kantine source
 * whichever programme page lists it, because the main programme also lists some Kantine nights (#2557).
 */
internal fun berghainSourceId(
    floors: List<String>,
    eventId: String
): String = (if (isKantine(floors)) KANTINE_SOURCE_ID_PREFIX else EventSource.BERGHAIN.sourceIdPrefix) + eventId

/** Whether [sourceUrl] is the Kantine programme page, whose source owns the Kantine nights. */
internal fun isKantinePage(sourceUrl: String): Boolean = KANTINE_PAGE_PATH in sourceUrl

private const val KANTINE_PAGE_PATH = "/kantine-am-berghain/"

/**
 * Whether a Halle row is an exhibition: the event page's text calls it an `Ausstellung` or an
 * `exhibition` (#2265). The listing gives no other tell, since it bills the show's title in the
 * lineup slot of a club night.
 */
internal fun isHalleExhibition(
    floors: List<String>,
    description: String?
): Boolean = floors.any { it.contains(HALLE_FLOOR, ignoreCase = true) } && description != null && EXHIBITION_WORD.containsMatchIn(description)

private const val HALLE_FLOOR = "Halle"

private val EXHIBITION_WORD = Regex("""\b(?:ausstellung|exhibition)\b""", RegexOption.IGNORE_CASE)

/** Floor label identifying the adjacent concert hall (vs. the Berghain building's club floors). */
private const val KANTINE_MARKER = "Kantine"

/**
 * The performers one lineup slot names: `Agata B2B Cunt Remember` is two acts, `Booty Carrell DJ
 * (Vinyl) Warm-up` is one. Shared by the programme and the event page, so a running-order slot
 * names the acts the programme billed. Why each split is safe: [BerghainOverviewPageScraper].
 * A [PROGRAMME_ITEM] names no act, whatever it holds.
 */
internal fun splitSlot(text: String): List<String> = splitSlotParts(text).map { it.text }

/** [splitSlot] with each act a `b2b` joins to the act before it marked (#5753). */
internal fun splitSlotParts(text: String): List<SlotPart> =
    if (PROGRAMME_ITEM.matches(text.trim())) {
        emptyList()
    } else {
        text.split(SLOT_SEPARATOR).flatMap { group ->
            b2bParts(group)
                .map { part -> part.mapText { stripLineupBracket(it.replace(SLOT_DESCRIPTION, "").replace(SLOT_WORK, "").trim()) } }
                .filter { it.text.isNotBlank() && !isNonArtistName(it.text) }
                .firstUnpaired()
        }
    }

/**
 * A slot wholly in double quotes is the title of a talk or a market on a concert night (#4506). The label that says
 * so is a span of its own, absent from the programme page. An act that only opens with a quote, a nickname, stays.
 */
private val PROGRAMME_ITEM = Regex("""^".*"$""")

/**
 * The work an act presents in its slot: `Robert Henke presents Dust`. The performer opens a Berghain slot, so the
 * tail is the piece; a title elsewhere can open with a label instead, which is why this rule is the venue's.
 */
private val SLOT_WORK = Regex("""\s+(?:$PRESENTS_VERBS)\s+\S.*$""", RegexOption.IGNORE_CASE)

/**
 * What Kantine writes after a name to describe the slot, not the act: `Booty Carrell DJ (Vinyl)
 * Warm-up`, whose `+ Party` the [SLOT_SEPARATOR] already cut off (#1843). Each part is optional,
 * and only a whole tail comes off, so `DJ Koze` keeps its leading `DJ`.
 */
private val SLOT_DESCRIPTION =
    Regex("""(?:\s+dj)?(?:\s*\((?:all\s+)?vinyl(?:\s+only)?\))?(?:\s+warm[\s-]?up)?\s*$""", RegexOption.IGNORE_CASE)

/**
 * What separates the performers written into one slot, besides the [B2B_SEPARATOR] that [splitSlotParts] cuts at next:
 * a padded `+` (Kantine's `Dicken45 + Benito`, #1844), or a comma. The comma needs no padding, because the venue writes
 * the list both ways. A comma inside brackets is the act's origin and label, so `@ (US, 4AD)` is one act (#3793).
 */
private val SLOT_SEPARATOR = Regex("""\s+\+\s+|\s*,(?![^()]*\))\s*""")
