package de.norm.events.scraper.schaubuehne

import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.descriptionText
import org.jsoup.nodes.Document

/** What a Schaubühne production page adds to its performances: the text and the image. */
data class SchaubuehneProduction(
    val description: String?,
    val imageUrl: String?
) {
    fun applyTo(event: ScrapedEvent): ScrapedEvent = event.copy(description = description ?: event.description, imageUrl = imageUrl ?: event.imageUrl)
}

/**
 * Pure HTML parser for a production page (`/de/produktionen/<slug>.html`). The text is the first block
 * of paragraphs after the `h1` and its credits, sometimes with `div`s pasted from a PDF around them. The
 * credits list below it (`Bühne:` in `span.text-uppercase`) and the press quotes are not read. The
 * page names no `hreflang`: its language switch (`a.sprachswitchlink`) links the English page, which
 * has the same shape.
 */
class SchaubuehneProductionPageScraper {
    fun scrape(document: Document): SchaubuehneProduction? {
        val description = description(document)
        val image = document.selectFirst("meta[property=og:image]")?.absUrl("content").blankToNull()
        return SchaubuehneProduction(description, image).takeIf { description != null || image != null }
    }

    fun description(document: Document): String? =
        document
            .selectFirst("h1")
            ?.parent()
            ?.parent()
            ?.select("div.my-3:has(p):not(:has(span.text-uppercase))")
            ?.firstOrNull()
            ?.descriptionText()
            .blankToNull()

    /** The English page, from the language switch. */
    fun englishPage(document: Document): String? = document.selectFirst("a.sprachswitchlink[href*=/en/]")?.absUrl("href").blankToNull()
}
