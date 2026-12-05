package de.norm.events.scraper.schlossparktheater

import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.writeMarkup
import org.jsoup.nodes.Document

/**
 * Pure HTML parser for a Schlosspark Theater production page (`/produktionen/<slug>.html`), which
 * every performance of the production shares. The text is the run of `p` children of
 * `#mainColumn` up to its first `hr`; the press quotes, trailer and dates follow it.
 *
 * The text keeps its bold and italic (#6023): the house sets a quote or a note in italic (`_Der Abend basiert auf dem Buch
 * „Weihnacht at Tiffany‘s“._`) and bolds a phrase in the prose. Nothing in the scraper reads it.
 */
class SchlossparkTheaterProductionPageScraper(
    private val keepMarkup: Boolean = true
) {
    fun scrape(document: Document): String? {
        val column = document.selectFirst("#werkdetail #mainColumn") ?: return null
        return column
            .children()
            .takeWhile { it.tagName() != "hr" }
            .filter { it.tagName() == "p" }
            .mapNotNull { paragraph -> (if (keepMarkup) paragraph.clone().also { it.writeMarkup() } else paragraph).text().blankToNull() }
            .joinToString("\n\n")
            .blankToNull()
    }
}
