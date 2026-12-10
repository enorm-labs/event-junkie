package de.norm.events.scraper

import org.jsoup.Jsoup
import org.jsoup.parser.Parser

// The string readers every scraper needs, whatever markup or payload it reads. The DOM helpers
// are in ScrapingExtensions.

/**
 * Trims this string and returns `null` when it is null, empty, or all whitespace.
 *
 * An API that omits a field and one that sends `""` both mean "absent", and only `null` reaches
 * [ScrapedEvent] as one.
 */
fun String?.blankToNull(): String? = this?.trim()?.takeIf { it.isNotBlank() }

/**
 * Decodes the HTML entities a CMS writes into the JSON and script blocks it renders.
 *
 * Jsoup hands script content back as raw text, so `&amp;` otherwise survives into the title, the
 * title-derived headliner and both slugs (`scala-amp-kolacny-brothers`).
 */
fun decodeHtmlEntities(raw: String): String = Parser.unescapeEntities(raw.trim(), false).trim()

/**
 * `&` when this URL already carries a query string, `?` when it does not.
 *
 * An importer appends its parsing parameters to an entry-point URL that the event source
 * configures either way (ADR-007).
 */
fun String.querySeparator(): Char = if ('?' in this) '&' else '?'

/** A run of whitespace, for splitting a line into words or flattening one to single spaces. */
val WHITESPACE = Regex("""\s+""")

/** A `<br>` tag in raw HTML, which ends a line of the text it renders. */
val LINE_BREAK_TAG = Regex("""<br\s*/?>""", RegexOption.IGNORE_CASE)

/**
 * Flattens every run of whitespace in this string to one space, and trims both ends.
 *
 * Jsoup's `text()` and `ownText()` already do this. A string from anywhere else — `wholeText()`,
 * a `<br>`-split line, a JSON field — can still carry the source's line breaks.
 */
fun String.collapseWhitespace(): String = replace(WHITESPACE, " ").trim()

/** Length of the leading `HH:mm` a venue prefixes to a longer clock string (`HH:mm:ss`). */
const val HH_MM_LENGTH = 5

/**
 * Flattens an HTML body into plain text with the source's paragraphs and lines kept, the shape
 * [descriptionText] gives a DOM element. A paragraph ends with a blank line: a closing `</p>`,
 * heading, list, table or quote, a `<br>` after another one or after a `</div>`, and in a body
 * with no tags a blank line. Every other `<br>`, `</div>` and newline ends a line. `null` for a
 * missing or empty body. For a JSON payload that carries its text as HTML (Elfsight, radar).
 * A list item's line opens with [LIST_ITEM], as in [descriptionText] (#6243).
 *
 * With [keepMarkup], the body's headings, bold and italic stay as [de.norm.events.common.DescriptionMarkup], written by
 * the same [writeMarkup] as [descriptionText]'s (#6023). Off by default.
 */
fun htmlParagraphText(
    html: String?,
    keepMarkup: Boolean = false
): String? {
    val raw = html.blankToNull() ?: return null
    val plain = !ANY_TAG.containsMatchIn(raw)
    val source = if (!plain && (keepMarkup || LIST_ITEM_TAG.containsMatchIn(raw))) prepared(raw, keepMarkup) else raw
    val marked = source.replace(PARAGRAPH_END_PATTERN, "\n$PARAGRAPH_END\n").replace(BLOCK_BREAK_PATTERN, "\n")
    val out = StringBuilder()
    var gap = ""
    Jsoup.parse(marked).wholeText().lines().map { it.trim() }.forEach { line ->
        if (line == PARAGRAPH_END || (plain && line.isEmpty())) {
            gap = "\n\n"
        } else if (line.isNotEmpty()) {
            if (out.isNotEmpty()) out.append(gap.ifEmpty { "\n" })
            out.append(line)
            gap = ""
        }
    }
    return out.toString().blankToNull()
}

/**
 * [html] with its list markers, and with [keepMarkup] its markup markers, written in. Serialised as it came: no pretty-printing,
 * which would add line breaks.
 */
private fun prepared(
    html: String,
    keepMarkup: Boolean
): String {
    val document = Jsoup.parseBodyFragment(html)
    document.outputSettings().prettyPrint(false)
    val body = document.body()
    if (keepMarkup) body.writeMarkup()
    body.select("li").forEach { it.markListItem() }
    return body.html()
}

private val LIST_ITEM_TAG = Regex("""(?i)<li[\s>]""")

/**
 * A `<br>` that follows another one or a closing `</div>` renders as a blank line, as a closing paragraph-level block does.
 * A `<br>` may carry attributes: SO36's editor writes `<br style="…">` (event 11759).
 */
private val PARAGRAPH_END_PATTERN =
    Regex("""(?i)</(?:p|h[1-6]|blockquote|ul|ol|table|section|article)>|(?:<br\b[^>]*>|</div>)\s*<br\b[^>]*>""")

private val ANY_TAG = Regex("""<[a-zA-Z/][^>]*>""")

/** A private-use character, so the paragraph mark survives the tag stripping. */
private const val PARAGRAPH_END = "\uE002"

private val BLOCK_BREAK_PATTERN = Regex("""(?i)<br\b[^>]*>|</(?:div|li|tr)>""")
