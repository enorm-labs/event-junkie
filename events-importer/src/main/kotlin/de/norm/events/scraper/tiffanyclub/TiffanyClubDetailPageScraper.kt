package de.norm.events.scraper.tiffanyclub

import de.norm.events.genretag.isGenreLabel
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.TextNode

/**
 * Pure HTML parser for a Tiffany Club `/event/<slug>/` page, which adds one thing to the listing:
 * the blurb. It is the first text widget of the `single-post` template. The guest-list note
 * beside it is boilerplate, and the popups outside the template hold forms.
 *
 * Its paragraphs are kept apart by a blank line, and a `<br>` inside one stays a line break: `MUSIK:` heads a list of
 * styles, one per line (events 18620, 18621).
 *
 * The blurb stays plain on purpose (#6023): its bold is layout, promo shouts (`**ALLE TICKETS KOSTEN NUR 1€!**`) and labels
 * (`**LOCATION:** TIFFANY CLUB`, `**Was dich erwartet:**`).
 */
class TiffanyClubDetailPageScraper {
    fun scrapeDescription(document: Document): String? =
        document
            .select("[data-elementor-type=single-post] .elementor-widget-text-editor")
            .map { widget -> widget.select("p").map(::paragraphText).filter { p -> p.any(Char::isLetterOrDigit) } }
            .firstOrNull { paragraphs -> paragraphs.isNotEmpty() && !paragraphs.first().startsWith(GUEST_LIST_NOTE) }
            ?.joinToString("\n\n")

    /** [paragraph]'s text with each `<br>` as a line break, and each line's whitespace collapsed as [Element.text] does. */
    private fun paragraphText(paragraph: Element): String {
        val copy = paragraph.clone()
        copy.select("br").forEach { it.replaceWith(TextNode(LINE_BREAK)) }
        return copy
            .text()
            .split(LINE_BREAK)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .joinToString("\n")
    }

    /**
     * The decades a blurb's `Musik:` line names that the genre vocabulary knows, as the venue spells them (event 16273):
     * `Musik: Klassiker der 70er, 80er, 90er & 2000er sowie die angesagtesten Hits von heute` gives `80er, 90er, 2000er`.
     * The vocabulary has no tag for the 70s or for "today's hits", so those give nothing. A `MUSIK:` line with nothing after the
     * colon heads the lines below it, up to the paragraph's end.
     */
    fun musicGenre(description: String?): String? =
        description
            ?.let(::musicText)
            ?.let { line ->
                DECADE
                    .findAll(line)
                    .map { it.value }
                    .filter(::isGenreLabel)
                    .distinct()
                    .toList()
            }?.takeIf { it.isNotEmpty() }
            ?.joinToString(", ")

    /** The text after the `Musik:` label, or the lines below a bare label up to the paragraph's end. */
    private fun musicText(description: String): String? {
        val lines = description.lines()
        val (at, label) = lines.withIndex().firstNotNullOfOrNull { (i, line) -> MUSIC_LINE.find(line)?.let { i to it } } ?: return null
        val rest = label.groupValues[1].trim()
        return rest.ifEmpty { lines.drop(at + 1).takeWhile { it.isNotBlank() }.joinToString(", ") }.ifBlank { null }
    }

    private companion object {
        /** A private-use character no page text holds, standing in for a `<br>` while [Element.text] collapses whitespace. */
        const val LINE_BREAK = "\uE000"

        const val GUEST_LIST_NOTE = "Hinweis zur Gästeliste"

        val MUSIC_LINE = Regex("""^\s*Musik\s*:\s*(.*)""", RegexOption.IGNORE_CASE)

        /** `80er`, `90s`, `2000er`; a bare year is not a decade. */
        val DECADE = Regex("""(?<![\p{L}\d])(?:\d0|\d{3}0)(?:er|s)(?![\p{L}\d])""", RegexOption.IGNORE_CASE)
    }
}
