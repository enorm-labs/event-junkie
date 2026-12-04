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

    /** How many headings, bold spans and italic spans [text] holds: a translation must keep all three (#5966). */
    fun counts(text: String): Counts {
        val unbolded = BOLD_SPAN.replace(text, "$1")
        return Counts(HEADING_LINE.findAll(text).count(), BOLD_SPAN.findAll(text).count(), ITALIC_SPAN.findAll(unbolded).count())
    }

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
