package de.norm.events.scraper.tiffanyclub

import de.norm.events.genretag.isGenreLabel
import org.jsoup.nodes.Document

/**
 * Pure HTML parser for a Tiffany Club `/event/<slug>/` page, which adds one thing to the listing:
 * the blurb. It is the first text widget of the `single-post` template. The guest-list note
 * beside it is boilerplate, and the popups outside the template hold forms.
 *
 * The blurb stays plain on purpose (#6023): its bold is layout, promo shouts (`**ALLE TICKETS KOSTEN NUR 1€!**`) and labels
 * (`**LOCATION:** TIFFANY CLUB`, `**Was dich erwartet:**`).
 */
class TiffanyClubDetailPageScraper {
    fun scrapeDescription(document: Document): String? =
        document
            .select("[data-elementor-type=single-post] .elementor-widget-text-editor")
            .map { widget -> widget.select("p").map { it.text().trim() }.filter { p -> p.any(Char::isLetterOrDigit) } }
            .firstOrNull { paragraphs -> paragraphs.isNotEmpty() && !paragraphs.first().startsWith(GUEST_LIST_NOTE) }
            ?.joinToString("\n")

    /**
     * The decades a blurb's `Musik:` line names that the genre vocabulary knows, as the venue spells them (event 16273):
     * `Musik: Klassiker der 70er, 80er, 90er & 2000er sowie die angesagtesten Hits von heute` gives `80er, 90er, 2000er`.
     * The vocabulary has no tag for the 70s or for "today's hits", so those give nothing.
     */
    fun musicGenre(description: String?): String? =
        description
            ?.lineSequence()
            ?.firstNotNullOfOrNull { MUSIC_LINE.find(it)?.groupValues?.get(1) }
            ?.let { line ->
                DECADE
                    .findAll(line)
                    .map { it.value }
                    .filter(::isGenreLabel)
                    .distinct()
                    .toList()
            }?.takeIf { it.isNotEmpty() }
            ?.joinToString(", ")

    private companion object {
        const val GUEST_LIST_NOTE = "Hinweis zur Gästeliste"

        val MUSIC_LINE = Regex("""^\s*Musik\s*:\s*(.+)""", RegexOption.IGNORE_CASE)

        /** `80er`, `90s`, `2000er`; a bare year is not a decade. */
        val DECADE = Regex("""(?<![\p{L}\d])(?:\d0|\d{3}0)(?:er|s)(?![\p{L}\d])""", RegexOption.IGNORE_CASE)
    }
}
