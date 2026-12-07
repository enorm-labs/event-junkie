package de.norm.events.common

/**
 * The small Markdown subset a stored description may carry (#5857): a `## ` heading line, `**bold**` and `_italic_`.
 * Nothing else, never HTML. The importer writes it only for a scraper that opts in, so most descriptions hold none.
 *
 * A marker pair counts only at a word edge and around text that does not start or end with a space or the marker
 * itself. So `file_name`, `2*3**4` and a `_____` rule are text, and [stripMarkup] leaves them alone.
 */
object DescriptionMarkup {
    const val HEADING = "## "
    const val BOLD = "**"
    const val ITALIC = "_"

    internal val HEADING_LINE = Regex("""(?m)^## (?=\S)""")
    internal val BOLD_SPAN = Regex("""(?<![\p{L}\p{N}*])\*\*([^\s*](?:[^\n]*?[^\s*])??)\*\*(?![\p{L}\p{N}*])""")
    internal val ITALIC_SPAN = Regex("""(?<![\p{L}\p{N}_])_([^\s_](?:[^\n]*?[^\s_])??)_(?![\p{L}\p{N}_])""")

    private val SPAN_GAP = Regex("""\h+""")
    private val STRAY_BOLD = Regex("""\*\*""")
    private val STRAY_ITALIC = Regex("""(?<![\p{L}\p{N}])_|_(?![\p{L}\p{N}])""")

    /**
     * How many headings, bold spans and italic spans [text] holds: a translation must keep all three (#5966).
     *
     * **Spans of one kind that only spaces separate count as one** (#6096). `**a** **b**` and `**a b**` look the same, and a
     * translation may write either. A line break is not such a gap: no span crosses one, so spans on two lines stay two.
     */
    fun counts(text: String): Counts {
        val unbolded = BOLD_SPAN.replace(text, "$1")
        return Counts(HEADING_LINE.findAll(text).count(), runsOf(BOLD_SPAN, text), runsOf(ITALIC_SPAN, unbolded))
    }

    /**
     * How many markers [text] holds outside a span: a `**`, or a `_` at a word edge. A reply with more of them than its source
     * lost one side of a pair, and the other would show on the page. `file_name` and a URL's underscore are not counted.
     */
    fun strayMarkers(text: String): Int {
        val unbolded = BOLD_SPAN.replace(text, "$1")
        return STRAY_BOLD.findAll(unbolded).count() + STRAY_ITALIC.findAll(ITALIC_SPAN.replace(unbolded, "$1")).count()
    }

    private fun runsOf(
        span: Regex,
        text: String
    ): Int =
        span
            .findAll(text)
            .zipWithNext()
            .count { (previous, next) -> !SPAN_GAP.matches(text.substring(previous.range.last + 1, next.range.first)) } +
            if (span.containsMatchIn(text)) 1 else 0

    data class Counts(
        val headings: Int,
        val bold: Int,
        val italic: Int
    )
}

/**
 * [text] as plain text: the [DescriptionMarkup] markers gone, every word and line break kept. A text with no
 * markers comes back as it is. Whatever reads a description for its words, a genre or a cancellation, reads this.
 */
fun stripMarkup(text: String): String =
    DescriptionMarkup.ITALIC_SPAN.replace(
        DescriptionMarkup.BOLD_SPAN.replace(DescriptionMarkup.HEADING_LINE.replace(text, ""), "$1"),
        "$1"
    )

/** [stripMarkup] of a nullable description. */
fun stripMarkupOrNull(text: String?): String? = text?.let(::stripMarkup)
