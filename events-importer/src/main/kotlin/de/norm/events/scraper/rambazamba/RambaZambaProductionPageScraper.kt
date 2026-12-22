package de.norm.events.scraper.rambazamba

import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.descriptionText
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

/** What a RambaZamba performance page adds to every performance of its production: the text and the credit line. */
data class RambaZambaProduction(
    val description: String?,
    val subtitle: String?
) {
    /** The listing's label (`Premiere`) stays first: `Premiere · Ödön von Horváth in einer Fassung des RambaZamba Theaters`. */
    fun applyTo(event: ScrapedEvent): ScrapedEvent =
        event.copy(description = description, subtitle = listOfNotNull(event.subtitle, subtitle).joinToString(" · ").ifEmpty { null })
}

/**
 * Pure HTML parser for a performance page (`/de/spielplan/<slug>-<date>`), the `FragmentPage` that
 * opens over the Spielplan. The credit line (`von Richard O’Brien in einer Fassung des RambaZamba
 * Theaters`) is an `h2` below the title, or a line above it. Each `section` holds one text block. The production text is the first
 * block in long paragraphs: the house also writes each play in Leichte Sprache, one short sentence
 * a paragraph, and the English page puts that German block first.
 */
class RambaZambaProductionPageScraper {
    fun scrape(document: Document): RambaZambaProduction? {
        val page = document.selectFirst("[g-component=FragmentPage]") ?: return null
        val subtitle =
            (page.selectFirst("header h2") ?: page.selectFirst("header .page-header-title > div:not(:has(h1))"))
                ?.text()
                ?.replace('\u00a0', ' ')
                ?.replace(SPACES, " ")
                ?.trim()
                .blankToNull()
        return RambaZambaProduction(description(document), subtitle).takeIf { it.description != null || it.subtitle != null }
    }

    /** The first text block whose paragraphs average [MIN_AVERAGE_PARAGRAPH] characters or more. */
    fun description(document: Document): String? =
        document
            .select("[g-component=FragmentPage] section > div[data-is-hidden]")
            .firstOrNull(::isProse)
            ?.descriptionText()

    private fun isProse(block: Element): Boolean {
        val paragraphs = block.select("p").map { it.text() }.filter(String::isNotBlank)
        return paragraphs.isNotEmpty() && paragraphs.sumOf(String::length) / paragraphs.size >= MIN_AVERAGE_PARAGRAPH
    }

    private companion object {
        /** Leichte Sprache averages about 40 characters a paragraph, the house's own text over 200. */
        const val MIN_AVERAGE_PARAGRAPH = 100
        val SPACES = Regex("""\s+""")
    }
}
