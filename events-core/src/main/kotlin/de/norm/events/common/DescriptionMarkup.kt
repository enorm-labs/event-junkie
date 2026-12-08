package de.norm.events.common

/**
 * The small Markdown subset a stored description may carry (#5857): a `## ` heading line, `**bold**` and `_italic_`.
 * Nothing else, never HTML. The importer writes it only for a scraper that opts in, so most descriptions hold none.
 *
 * A marker pair counts only at a word edge and around text that does not start or end with a space or the marker
 * itself. So `file_name`, `2*3**4` and a `_____` rule are text, and [stripMarkup] leaves them alone.
 *
 * A bold span never holds a `**`, so `**_EPICA_**s … **größer**` is two stray markers and one span, not one span of a whole sentence (#6155).
 */
object DescriptionMarkup {
    const val HEADING = "## "
    const val BOLD = "**"
    const val ITALIC = "_"

    internal val HEADING_LINE = Regex("""(?m)^## (?=\S)""")
    internal val BOLD_SPAN = Regex("""(?<![\p{L}\p{N}*])\*\*([^\s*](?:(?:(?!\*\*)[^\n])*?[^\s*])??)\*\*(?![\p{L}\p{N}*])""")
    internal val ITALIC_SPAN = Regex("""(?<![\p{L}\p{N}_])_([^\s_](?:[^\n]*?[^\s_])??)_(?![\p{L}\p{N}_])""")

    private val SPAN_GAP = Regex("""\h+""")
    private val STRAY_BOLD = Regex("""\*\*""")
    private val STRAY_ITALIC = Regex("""(?<![\p{L}\p{N}])_|_(?![\p{L}\p{N}])""")
    private val GLUED_SUFFIX = Regex("""(?<=[\p{L}\p{N}])(_?\*\*_?)(\p{Ll}{1,3})(?![\p{L}\p{N}*_])""")
    private val GLUED_ITALIC_SUFFIX = Regex("""(?<![\p{L}\p{N}_])_((?:[^\s_][^\n_]*?)?[\p{L}\p{N}])_(\p{Ll}{1,3})(?![\p{L}\p{N}*_])""")

    /** Private-use characters that stand in for a span's markers while the stray ones are removed. */
    private const val BOLD_MASK = '\uE000'
    private const val ITALIC_MASK = '\uE001'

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
     *
     * It counts exactly what one pass of [withoutStrayMarkers] removes, on the same masked text (#6144). Counted another way,
     * two overlapping spans (`_**_“**`) gave a count that no pass could bring to 0.
     */
    fun strayMarkers(text: String): Int {
        val masked = masked(text)
        return STRAY_BOLD.findAll(masked).count() + STRAY_ITALIC.findAll(STRAY_BOLD.replace(masked, "")).count()
    }

    /**
     * [text] without the markers [strayMarkers] counts, so a translation that lost one side of a pair keeps its words (#6134).
     * Each span's own markers are masked first, so they stay; `file_name` and a URL's underscore are left alone too.
     *
     * **One pass is not enough** (#6144). Removing a `**` can break the span beside it: in `_live_**Epica` the span ends
     * before a non-letter, and once the `**` goes, its `_` are stray. So the pass repeats until none is left. A pass removes
     * every marker [strayMarkers] counts, so the count of `*` and `_` bounds the loop.
     */
    fun withoutStrayMarkers(text: String): String =
        generateSequence(text) { previous -> previous.takeIf { strayMarkers(it) > 0 }?.let(::withoutStrayMarkersOnce) }
            .take(text.count { it == '*' || it == '_' } + 1)
            .last()

    /**
     * [text] with a short ending glued after a span moved inside it, so `**_EPICA_**s` reads `**_EPICAs_**` (#6155) and
     * `_METALLICA_s` reads `_METALLICAs_` (#6206). German writes a name's genitive without an apostrophe, and a closing
     * marker before a letter closes nothing. Only one to three lower-case letters move, so `**A**B**` and `2*3**4` stay.
     *
     * A lone `_` moves an ending only when it closes a span that opens at a word edge, with no `_` between. So the gender
     * form `Künstler_innen` and `file_name` stay as they are.
     */
    fun withGluedSuffixesInside(text: String): String = GLUED_ITALIC_SUFFIX.replace(GLUED_SUFFIX.replace(text, "$2$1"), "_$1$2_")

    private fun withoutStrayMarkersOnce(text: String): String =
        STRAY_ITALIC
            .replace(STRAY_BOLD.replace(masked(text), ""), "")
            .replace(BOLD_MASK, '*')
            .replace(ITALIC_MASK, '_')

    /** [text] with each bold span's markers, then each italic span's, swapped for a mask, so only stray markers stay visible. */
    private fun masked(text: String): String = mask(mask(text, BOLD_SPAN, BOLD.length, BOLD_MASK), ITALIC_SPAN, ITALIC.length, ITALIC_MASK)

    /** Swaps the [width] marker characters at both ends of each [span] match for [mask], which keeps every offset. */
    private fun mask(
        text: String,
        span: Regex,
        width: Int,
        mask: Char
    ): String =
        span.replace(text) { match ->
            mask.toString().repeat(width) + match.groupValues[1] + mask.toString().repeat(width)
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
