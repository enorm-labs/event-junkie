package de.norm.events.scraper

import de.norm.events.event.DescriptionLanguage
import io.github.oshai.kotlinlogging.KotlinLogging
import io.github.oshai.kotlinlogging.Level
import java.text.Normalizer

private val logger = KotlinLogging.logger {}

/**
 * One description the venue wrote in German and in English, cut at its marker (ADR-026 rule 2,
 * #330). [original] is the half the venue put first, [alt] the other. A shared head (title lines, a
 * line-up) and a shared tail go into both.
 */
data class BilingualDescription(
    val original: String,
    val alt: String
)

/**
 * This event with its description cut in two where the venue wrote both languages into it, else
 * unchanged. [ScrapedEvent.toEventEntity] calls it for every source, so a scraper does not.
 */
fun ScrapedEvent.withBilingualDescriptionSplit(): ScrapedEvent {
    if (descriptionAlt != null) return this
    val split = splitBilingualDescription(description)
    if (split == null && hasLanguageMarker(description)) {
        logger.at(Level.DEBUG) {
            message = "Description of '$title' has a language marker but no German and English halves, stored whole"
            payload = mapOf(LogFields.EVENT_SOURCE_ID to sourceId)
        }
    }
    return split?.let { copy(description = it.original, descriptionAlt = it.alt) } ?: this
}

/** Whether [text] holds a line that names a language or points at one. */
fun hasLanguageMarker(text: String?): Boolean = !text.isNullOrBlank() && text.lines().any { POINTER.containsMatchIn(it) || headingLanguage(it) != null }

/**
 * [text] cut into its German and English halves, or null when it is not one text in both.
 *
 * The cut is at a heading on a line of its own (`EN`, `[EN]`, `English:`, `// ENGLISH VERSION`,
 * `Deutsch`) or a separator (`English version above`). A pointer (`(for English please scroll
 * down)`, `[English below]`, `+++ English version see below +++`, `(Deutsche Version unten)`) is removed. With a pointer and no heading,
 * the cut is the line where the stop-word detection switches language for good.
 *
 * Lines before the first half that [DescriptionLanguage] cannot call are a shared head. A trailing
 * run of at least [MIN_TAIL_LINES] such lines is a shared tail: the line-up after the second half.
 * A single closing line stays with its half. Each half must detect as the language it is cut as,
 * and the two must differ. Anything less returns null, so the text is stored as published.
 * A blank line is the venue's paragraph break, and each half keeps it (SO36's ROLLER DISCO, event 16834).
 */
fun splitBilingualDescription(text: String?): BilingualDescription? {
    if (text.isNullOrBlank()) return null
    val raw = text.lines().map { it.trim() }
    val hasPointer = raw.any { POINTER.containsMatchIn(it) }
    val lines = raw.mapNotNull { line -> if (POINTER.containsMatchIn(line)) stripPointer(line) else line }
    val cut = byHeadings(lines) ?: if (hasPointer) byDetection(lines) else null
    return cut?.toBilingual()
}

/** The lines of one text, cut into a shared head and language sections. */
private data class Cut(
    val head: List<String>,
    val sections: List<Pair<DescriptionLanguage, List<String>>>
) {
    /** The two halves, or null unless exactly German and English are present and each reads as itself. */
    fun toBilingual(): BilingualDescription? {
        val nonEmpty = sections.filter { (_, lines) -> lines.any { it.isNotBlank() } }
        val (body, tail) = splitTail(nonEmpty)
        val halves = body.groupBy({ it.first }, { it.second }).mapValues { (_, parts) -> parts.flatten() }
        val confirmed = halves.size == 2 && halves.all { (language, lines) -> detect(lines) == language }
        if (!confirmed) return null
        val (first, second) = halves.keys.toList()
        val compose = { language: DescriptionLanguage -> trimEdgeRules(paragraphs(head + halves.getValue(language) + tail)) }
        return BilingualDescription(original = compose(first), alt = compose(second))
    }

    /** The trailing run of undetectable lines of the last section, when long enough to be a line-up. */
    private fun splitTail(sections: List<Pair<DescriptionLanguage, List<String>>>): Pair<List<Pair<DescriptionLanguage, List<String>>>, List<String>> {
        val last = sections.lastOrNull()
        val run = last?.second?.takeLastWhile { DescriptionLanguage.detect(it) == null }.orEmpty()
        val runLines = run.count { it.isNotBlank() }
        return if (last != null && runLines >= MIN_TAIL_LINES && runLines < last.second.count { it.isNotBlank() }) {
            sections.dropLast(1) + (last.first to last.second.dropLast(run.size)) to run
        } else {
            sections to emptyList()
        }
    }
}

/**
 * [text] without the rule lines (`____`, `~~~~`) and the blank lines beside them at its start and end.
 * A rule between two paragraphs is the venue's layout and stays. A text of only rules is returned
 * as it is.
 */
fun trimEdgeRules(text: String): String {
    val lines = text.lines()
    val first = lines.indexOfFirst { it.isNotBlank() && !RULE.matches(it) }
    if (first < 0) return text
    val last = lines.indexOfLast { it.isNotBlank() && !RULE.matches(it) }
    // Only a side that holds a rule is trimmed, so a text with none comes back byte for byte.
    val start = if (lines.subList(0, first).any { RULE.matches(it) }) first else 0
    val end = if (lines.subList(last + 1, lines.size).any { RULE.matches(it) }) last + 1 else lines.size
    return if (start == 0 && end == lines.size) text else lines.subList(start, end).joinToString("\n")
}

/**
 * [text] with the Mathematical Alphanumeric Symbols (U+1D400–U+1D7FF) that a venue pastes as fake bold or
 * italic (`𝗲𝘃𝗲𝗿𝘆`) turned into the letters and digits they stand for. Each such code point is folded on its
 * own, so a `²`, a ligature or a full-width letter elsewhere in the text stays.
 */
fun plainMathAlphanumerics(text: String): String {
    if (text.codePoints().noneMatch { it in MATH_ALPHANUMERICS }) return text
    return buildString {
        text.codePoints().forEach { codePoint ->
            if (codePoint in MATH_ALPHANUMERICS) {
                append(Normalizer.normalize(Character.toString(codePoint), Normalizer.Form.NFKC))
            } else {
                appendCodePoint(codePoint)
            }
        }
    }
}

private val MATH_ALPHANUMERICS = 0x1D400..0x1D7FF

/** [lines] joined, with one blank line for each run of them and none at either end. */
private fun paragraphs(lines: List<String>): String =
    lines
        .filterIndexed { i, line -> line.isNotBlank() || (i > 0 && lines[i - 1].isNotBlank()) }
        .joinToString("\n")
        .trim('\n')

/** The cut at headings and separators, or null when the text has none. */
private fun byHeadings(lines: List<String>): Cut? {
    val headings = lines.indices.mapNotNull { i -> headingLanguage(lines[i])?.let { i to it } }
    if (headings.isEmpty()) return null
    val preamble = lines.subList(0, headings.first().first)
    val sections =
        headings.mapIndexed { k, (index, language) ->
            val end = headings.getOrNull(k + 1)?.first ?: lines.size
            language to lines.subList(index + 1, end)
        }
    // Unmarked text before the first heading is the first half, after a shared head: title lines, a line-up.
    val lead = preamble.indices.firstOrNull { detect(preamble.subList(it, preamble.size)) != null } ?: preamble.size
    val firstHalf = preamble.subList(lead, preamble.size)
    val opening = detect(firstHalf)?.let { listOf(it to firstHalf) }.orEmpty()
    return Cut(preamble.subList(0, lead), opening + sections)
}

/**
 * The cut where the per-line detection switches language once and does not switch back.
 *
 * A rule line between the halves is the venue's own cut, and it is dropped. When the second half
 * opens with lines of its own that no detection calls (SO36's `ROLLER SKATE DISCO! / doors open
 * 6:00pm` after `+++++`, event 13792), those lines are its head. The lines before the first half
 * are then the first half's head, not a shared one.
 */
private fun byDetection(lines: List<String>): Cut? {
    val languages = lines.map { DescriptionLanguage.detect(it)?.language }
    val start = languages.indexOfFirst { it != null }
    val firstLanguage = languages.getOrNull(start)
    val switch = languages.indexOfFirst { it != null && it != firstLanguage }
    val secondLanguage = languages.getOrNull(switch)
    val lastOfFirst = languages.indexOfLast { it == firstLanguage }
    if (firstLanguage == null || secondLanguage == null || lastOfFirst > switch) return null
    val rule = (lastOfFirst + 1 until switch).firstOrNull { RULE.matches(lines[it]) }
    if (rule != null) {
        val ownHead = (rule + 1 until switch).any { lines[it].isNotBlank() }
        return Cut(
            head = if (ownHead) emptyList() else lines.subList(0, start),
            sections =
                listOf(
                    firstLanguage to lines.subList(if (ownHead) 0 else start, rule),
                    secondLanguage to lines.subList(rule + 1, lines.size)
                )
        )
    }
    // The lines between the halves that no detection calls go with the half they lean to.
    val cut = (lastOfFirst + 1 until switch).firstOrNull { DescriptionLanguage.leaning(lines[it]) == secondLanguage } ?: switch
    return Cut(
        head = lines.subList(0, start),
        sections = listOf(firstLanguage to lines.subList(start, cut), secondLanguage to lines.subList(cut, lines.size))
    )
}

/** The language of the text that follows [line], when [line] is a heading or a separator. */
private fun headingLanguage(line: String): DescriptionLanguage? {
    val trimmed = line.trim()
    val heading = HEADING.matchEntire(trimmed)?.let { if (it.groups["en"] != null) DescriptionLanguage.ENGLISH else DescriptionLanguage.GERMAN }
    // "English version above" ends the English half, so German follows.
    val separator = ABOVE.matchEntire(trimmed)?.let { if (it.groups["en"] != null) DescriptionLanguage.GERMAN else DescriptionLanguage.ENGLISH }
    return heading ?: separator
}

/** [line] without its pointer and the dashes around it, or null when nothing else is on it. */
private fun stripPointer(line: String): String? = line.replace(POINTER, "").trim { it.isWhitespace() || it in DECORATION }.ifEmpty { null }

private fun detect(lines: List<String>): DescriptionLanguage? = DescriptionLanguage.detect(lines.joinToString("\n"))?.language

/** Characters a venue puts around a marker: brackets, dashes, slashes, stars, plus signs, a colon. */
private const val DECORATION = "-–—_*+/\\|.:[]()"

private const val DECORATION_RUN = """[\s\-–—_*+/\\|.:\[\]()]*"""

/** A language named on a line of its own: `EN`, `[EN]`, `English:`, `// ENGLISH VERSION`, `— english version —`, `Deutsch`. */
private val HEADING =
    Regex(
        """$DECORATION_RUN(?:(?<en>en|eng|english|englisch)|(?<de>de|deu|deutsch|deutsche|german))(?:\s+version)?$DECORATION_RUN""",
        RegexOption.IGNORE_CASE
    )

/** A separator that names the half above it: `- - - English version above - - -`. */
private val ABOVE =
    Regex(
        """$DECORATION_RUN(?:(?<en>english|englische)|(?<de>german|deutsche))\s+version\s+(?:above|oben)$DECORATION_RUN""",
        RegexOption.IGNORE_CASE
    )

/** A note that the other language follows somewhere below, without marking where. */
private val POINTER =
    Regex(
        """[\[(]?\s*(?:for english,?\s+please\s+scroll\s+down|scroll\s+down\s+for\s+english|""" +
            """(?:english|german)(?:\s+version)?(?:\s+see)?\s+below|deutsche\s+version\s+unten)\s*[\])]?""",
        RegexOption.IGNORE_CASE
    )

/** A line drawn as a rule: three or more rule characters and nothing else. */
private val RULE = Regex("""\s*[_\-–—*+=~#•·]{3,}\s*""")

/** Fewer trailing lines than this are the second half's own sign-off, not a shared line-up. */
private const val MIN_TAIL_LINES = 2
