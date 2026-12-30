package de.norm.events.scraper.so36

import de.norm.events.event.ArtistRole
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.isNonArtistName
import org.jsoup.nodes.Document

/**
 * The acts a show night lists one to a paragraph under `Performers & Dancers :` and `Music :` labels, each list up to
 * the next blank paragraph (`Hoochie Koo`, event 22299). A `feat. <act>` line features its act with the one before, and
 * a `special guests: <act> & more` line bills the act alone. Fewer than two acts in all is a note, not a list.
 */
internal fun labelledActs(document: Document): List<ScrapedArtist> {
    val lines = document.select(".product_description p").map { it.text().replace(NBSP, ' ').trim() }
    val acts =
        lines
            .indices
            .filter { ACTS_LABEL.matches(lines[it]) }
            .flatMap { label -> lines.drop(label + 1).takeWhile { it.isNotBlank() && !ACTS_LABEL.matches(it) } }
            .mapNotNull(::labelledAct)
            .distinctBy { it.name }
            .filterNot { isNonArtistName(it.name) }
    return acts.takeIf { it.size >= MIN_ACTS }.orEmpty()
}

/**
 * The paragraphs, with each run of short one-line paragraphs after a label ending in `:` joined to the label a line at
 * a time: `Music :`, then `Bella & The Bizarre`, then `Martin Willie` reads as one paragraph of three lines (event 22299).
 * A `null` paragraph, such as a lone `&nbsp;`, ends the run and is dropped.
 */
internal fun listUnderLabel(paragraphs: List<String?>): List<String> {
    val blocks = mutableListOf<String>()
    var open = false
    paragraphs.forEach { paragraph ->
        when {
            paragraph == null -> {
                open = false
            }

            open && isListLine(paragraph) -> {
                blocks[blocks.lastIndex] = blocks.last() + "\n" + paragraph
            }

            else -> {
                blocks += paragraph
                open = isListLine(paragraph) && paragraph.trimEnd().endsWith(':')
            }
        }
    }
    return blocks
}

private fun isListLine(paragraph: String): Boolean = '\n' !in paragraph && paragraph.length <= LIST_LINE_MAX

private fun labelledAct(line: String): ScrapedArtist? {
    val featured = FEATURED_LINE.find(line)
    val name =
        (featured?.groupValues?.get(1) ?: line)
            .replace(GUESTS_LABEL, "")
            .replace(AND_MORE_TAIL, "")
            .trim()
    return name.blankToNull()?.let { ScrapedArtist(name = it, role = ArtistRole.HEADLINER, featuredWithPrevious = featured != null) }
}

/** `Performers & Dancers :`, `Music :` as a paragraph of its own. */
private val ACTS_LABEL = Regex("""(?:performers?(?:\s*&\s*dancers?)?|music)\s*:""", RegexOption.IGNORE_CASE)

/** `feat. Rasp Thorne` as a line of its own. */
private val FEATURED_LINE = Regex("""^(?:feat\.?|ft\.|featuring)\s+(.+)$""", RegexOption.IGNORE_CASE)

/** `special guests:` before the act. */
private val GUESTS_LABEL = Regex("""^special\s+guests?\s*:\s*""", RegexOption.IGNORE_CASE)

/** `& more`, `and more`, `+ more` after the last act. */
private val AND_MORE_TAIL = Regex("""\s*(?:&|\+|and|und)\s+(?:more|mehr)\s*$""", RegexOption.IGNORE_CASE)

private const val MIN_ACTS = 2
private const val LIST_LINE_MAX = 60
private const val NBSP = Typography.nbsp
