package de.norm.events.scraper

import de.norm.events.common.DescriptionMarkup
import java.text.Normalizer

/**
 * [text] with each run of fake bold or italic letters (`𝗲𝘃𝗲𝗿𝘆 𝗪𝗲𝗱𝗻𝗲𝘀𝗱𝗮𝘆`) written as the [DescriptionMarkup] span it stands
 * for, `**every Wednesday**`. A venue that pastes from a social post stresses words this way (events 15834, 5123). For a
 * scraper that keeps markup (#6023). The others leave the letters to [plainMathAlphanumerics].
 *
 * A run is a line's letters of one style, with the spaces and punctuation between them (`𝗙𝗟𝗜𝗡𝗧𝗔* 𝘁𝗼`). A run glued to another
 * letter, or next to a `*` or `_`, could not close as a span, so its letters are folded plain. So are the styles that carry no
 * stress: script, fraktur, double-struck and monospace.
 */
fun mathAlphanumericsAsMarkup(text: String): String {
    if (text.codePoints().noneMatch { it in MATH_ALPHANUMERIC_BLOCK }) return text
    return text.lines().joinToString("\n", transform = ::lineAsMarkup)
}

private fun lineAsMarkup(line: String): String {
    val chars = line.codePoints().toArray().map(::styled)
    val out = StringBuilder()
    var i = 0
    while (i < chars.size) {
        val style = chars[i].style
        if (style == Style.PLAIN) {
            out.append(chars[i].text)
            i++
            continue
        }
        var end = i
        var j = i + 1
        while (j < chars.size && (chars[j].style == style || chars[j].isNeutral)) {
            if (chars[j].style == style) end = j
            j++
        }
        val run = chars.subList(i, end + 1).joinToString("") { it.text }
        val before = out.lastOrNull()
        val after = chars.getOrNull(end + 1)?.text?.firstOrNull()
        out.append(if (closesAsSpan(before, after)) style.wrap(run) else run)
        i = end + 1
    }
    return out.toString()
}

private fun closesAsSpan(
    before: Char?,
    after: Char?
): Boolean = listOfNotNull(before, after).none { it.isLetterOrDigit() || it == '*' || it == '_' }

private enum class Style(
    private val open: String,
    private val close: String
) {
    PLAIN("", ""),
    BOLD(DescriptionMarkup.BOLD, DescriptionMarkup.BOLD),
    ITALIC(DescriptionMarkup.ITALIC, DescriptionMarkup.ITALIC),
    BOLD_ITALIC(DescriptionMarkup.BOLD + DescriptionMarkup.ITALIC, DescriptionMarkup.ITALIC + DescriptionMarkup.BOLD)
    ;

    fun wrap(run: String): String = "$open$run$close"
}

/** One code point of a line: its text, folded plain when it is a math letter, and the stress it carried. */
private class StyledChar(
    val text: String,
    val style: Style,
    val isNeutral: Boolean
)

private fun styled(codePoint: Int): StyledChar {
    val text = Character.toString(codePoint)
    if (codePoint !in MATH_ALPHANUMERIC_BLOCK && codePoint != ITALIC_SMALL_H) {
        return StyledChar(text, Style.PLAIN, isNeutral = !Character.isLetterOrDigit(codePoint) && codePoint != '_'.code)
    }
    return StyledChar(Normalizer.normalize(text, Normalizer.Form.NFKC), styleOf(codePoint), isNeutral = false)
}

@Suppress("MagicNumber") // The ranges are the Unicode block's own layout.
private fun styleOf(codePoint: Int): Style =
    when (codePoint) {
        ITALIC_SMALL_H -> Style.ITALIC
        in 0x1D400 until 0x1D6A4 -> LETTER_STYLES[(codePoint - 0x1D400) / LETTERS_PER_STYLE]
        in 0x1D6A4..0x1D6A5 -> Style.ITALIC
        in 0x1D6A8..0x1D6E1, in 0x1D756..0x1D78F, in 0x1D7CA..0x1D7CB, in 0x1D7CE..0x1D7D7, in 0x1D7EC..0x1D7F5 -> Style.BOLD
        in 0x1D6E2..0x1D71B -> Style.ITALIC
        in 0x1D71C..0x1D755, in 0x1D790..0x1D7C9 -> Style.BOLD_ITALIC
        else -> Style.PLAIN
    }

/** The block's Latin alphabets in order, 52 letters each: bold, italic, bold italic, script, bold script, fraktur, … */
private val LETTER_STYLES =
    listOf(
        Style.BOLD,
        Style.ITALIC,
        Style.BOLD_ITALIC,
        Style.PLAIN,
        Style.BOLD,
        Style.PLAIN,
        Style.PLAIN,
        Style.BOLD,
        Style.PLAIN,
        Style.BOLD,
        Style.ITALIC,
        Style.BOLD_ITALIC,
        Style.PLAIN
    )

private const val LETTERS_PER_STYLE = 52

private val MATH_ALPHANUMERIC_BLOCK = 0x1D400..0x1D7FF

/** `ℎ`, which stands in for the italic small h the block leaves out. */
private const val ITALIC_SMALL_H = 0x210E
