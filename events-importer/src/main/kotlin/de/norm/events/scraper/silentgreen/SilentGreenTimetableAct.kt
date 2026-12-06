package de.norm.events.scraper.silentgreen

import de.norm.events.event.ArtistRole
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.isNonArtistName
import java.time.LocalDate

/** One act of a house festival's timetable, on its [day], or on every day of the run when `null`. */
data class SilentGreenTimetableAct(
    val day: LocalDate?,
    val artist: ScrapedArtist
)

/**
 * The acts a house festival's timetable bills, one slot per blurb paragraph, each on the day of the heading above it
 * (`Samstag, 5.12.`). A line under no heading, or under one [runDay] cannot place, plays every day (#6059).
 */
internal fun silentGreenTimetable(
    paragraphs: List<String>,
    runStart: LocalDate?
): List<SilentGreenTimetableAct> {
    var day: LocalDate? = null
    return paragraphs.mapNotNull { paragraph ->
        val text = paragraph.replace(' ', ' ').trim()
        val heading = DAY_HEADING.matchEntire(text)
        if (heading != null) {
            val (dayOfMonth, month) = heading.destructured
            day = runStart?.let { runDay(it, month.toInt(), dayOfMonth.toInt()) }
            null
        } else {
            silentGreenTimetableAct(text)?.let { SilentGreenTimetableAct(day, it) }
        }
    }
}

/**
 * The act a timetable line bills: `15:30–16 Uhr | Musicboard Berlin präsentiert: Konzert Julian Brown | Kuppelhalle`.
 * `Konzert` and `Chorkonzert` bill a headliner, `DJ-Set von` a DJ, and the host in front of `präsentiert` nobody. Any other
 * line (a reading, a tour, the market, a film) bills nobody.
 */
internal fun silentGreenTimetableAct(line: String): ScrapedArtist? {
    val (label, slot) = TIMETABLE_ACT.find(line.replace(' ', ' ').trim())?.destructured ?: return null
    val name = slot.replace(BRACKETED_ASIDE, "").trim()
    if (name.isEmpty() || isNonArtistName(name)) return null
    val role = if (label.startsWith("DJ", ignoreCase = true)) ArtistRole.DJ else ArtistRole.HEADLINER
    return ScrapedArtist(name = name, role = role)
}

/** A day heading, `Samstag, 5.12.`, capturing the day and the month. */
private val DAY_HEADING = Regex("""\p{L}{2,10}\.?,?\s*(\d{1,2})\.(\d{1,2})\.?""")

/** `<time> Uhr | [<host> präsentiert[:]] (Konzert|Chorkonzert|DJ-Set von) <name> | <room>`, capturing the label and the name. */
private val TIMETABLE_ACT =
    Regex(
        """^\d{1,2}(?::\d{2})?(?:\s*[–-]\s*\d{1,2}(?::\d{2})?)?\s*Uhr\s*\|\s*(?:[^|]{2,80}?\s+präsentiert:?\s+)?""" +
            """(Chorkonzert|Konzert|DJ-Set\s+von)\s+([^|]+?)\s*(?:\||$)""",
        RegexOption.IGNORE_CASE
    )

/** A bracketed aside after a name, `Georgia York (Moreton)`, with the space before it. */
private val BRACKETED_ASIDE = Regex("""\s*\([^)]*\)""")
