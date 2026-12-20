package de.norm.events.scraper.humboldthain

import de.norm.events.genretag.descriptionGenres
import de.norm.events.genretag.genreFamily
import de.norm.events.genretag.isGenreLabel
import de.norm.events.scraper.WHITESPACE
import de.norm.events.scraper.parseClock
import de.norm.events.slug.SlugGenerator
import java.time.LocalTime

/**
 * The styles the first line of [description] with two or more of them names, or null: `Trance, House, Bounce and Pop` (event 20179),
 * `Ob Techno, Drum and Bass, Disco oder …` (event 20176). One style alone is often an act's, not the night's, so the
 * house genre stays.
 */
internal fun humboldthainGenre(description: String?): String? =
    description
        ?.lines()
        ?.firstNotNullOfOrNull { line -> styleList(line) ?: descriptionGenres(line).takeIf { it.size >= MIN_STYLES } }
        ?.joinToString(", ")

/** The items of a line that lists styles and nothing else. Prose is left to [descriptionGenres], which skips `House` as a plain word. */
private fun styleList(line: String): List<String>? =
    line
        .split(STYLE_BREAK)
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .takeIf { items -> items.size >= MIN_STYLES && items.all(::isStyle) }

private fun isStyle(item: String): Boolean =
    item.split(WHITESPACE).size <= MAX_STYLE_WORDS && (isGenreLabel(item) || genreFamily(SlugGenerator.slugify(item)) != null)

/**
 * The end of the line that is only a clock range, `22-10 Uhr` (event 20182) or `Time: 23:00-06:00` (event 20179). The range
 * must open at [start], so a bar's or a garden's hours are not the night's.
 */
internal fun humboldthainEnd(
    description: String?,
    start: LocalTime?
): LocalTime? =
    description
        ?.lines()
        ?.mapNotNull { CLOCK_RANGE.matchEntire(it.trim())?.destructured }
        ?.firstOrNull { (from, _) -> start != null && clock(from) == start }
        ?.let { (_, until) -> clock(until) }
        ?.takeIf { it != start }

private fun clock(text: String): LocalTime? = parseClock(if (text.length <= 2) "$text:00" else text.replace('.', ':'))

private const val MIN_STYLES = 2
private const val MAX_STYLE_WORDS = 2
private val STYLE_BREAK = Regex("""[,/&•|]|\s(?:and|und)\s""", RegexOption.IGNORE_CASE)
private val CLOCK_RANGE =
    Regex("""(?:(?:time|zeit|uhrzeit)\s*:\s*)?(\d{1,2}(?:[:.]\d{2})?)\s*[-–—]\s*(\d{1,2}(?:[:.]\d{2})?)(?:\s*(?:uhr|h))?""", RegexOption.IGNORE_CASE)
