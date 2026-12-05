package de.norm.events.scraper.distel

import de.norm.events.scraper.LINE_UP_WORD
import de.norm.events.scraper.descriptionText
import de.norm.events.scraper.isNonArtistName
import de.norm.events.scraper.splitSegmentOnConjunctions
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

/** What a DISTEL show page adds to its performances: the text, the stage photo and a guest show's cast. */
data class DistelShow(
    val description: String?,
    val imageUrl: String?,
    val lineup: List<String> = emptyList()
)

/**
 * Pure HTML parser for a DISTEL show page (`/spielplan/event/<slug>/`). One page serves every
 * performance of the show, so it is read once per show. The text is the `ce_text` paragraphs and
 * the running time under them, a blank line between each (event 5984); the photo is the header image. A guest show can name its cast in a
 * paragraph that opens with a bold `LINE UP` (#3673); the ensemble's shows name theirs only in prose.
 *
 * The text keeps its bold and italic (#6023): the venue bolds a show's title or an author's name where the prose names
 * them (`Bei **MISSVERSTEHEN SIE MICH RICHTIG** …`).
 */
class DistelShowPageScraper {
    fun scrape(document: Document): DistelShow {
        val reader = document.selectFirst(".mod_event_reader .event_full")
        return DistelShow(
            description = reader?.let(::text),
            imageUrl = reader?.selectFirst(".head img[src]")?.absUrl("src")?.takeIf { it.isNotEmpty() },
            lineup = reader?.select(".text .ce_text p")?.firstNotNullOfOrNull(::lineupOf).orEmpty()
        )
    }

    /** The `ce_text` paragraphs and the running time with their bold and italic, a blank line between each; `null` when empty. */
    internal fun text(reader: Element): String? =
        reader
            .select(PARAGRAPHS)
            .mapNotNull { it.descriptionText(keepMarkup = true) }
            .joinToString("\n\n")
            .ifBlank { null }

    /** `<p><strong>LINE UP</strong><br><strong>A, B & C</strong></p>` bills A, B and C. */
    private fun lineupOf(paragraph: Element): List<String>? {
        if (paragraph.selectFirst("strong")?.text()?.let(LINE_UP::matches) != true) return null
        return paragraph
            .text()
            .replaceFirst(LINE_UP_PREFIX, "")
            .split(',')
            .flatMap { splitSegmentOnConjunctions(it.trim()) }
            .filterNot(::isNonArtistName)
    }

    private companion object {
        const val PARAGRAPHS = ".text .ce_text p, .text .times"
        val LINE_UP = Regex("""$LINE_UP_WORD:?""", RegexOption.IGNORE_CASE)
        val LINE_UP_PREFIX = Regex("""^\s*$LINE_UP_WORD:?\s*""", RegexOption.IGNORE_CASE)
    }
}
