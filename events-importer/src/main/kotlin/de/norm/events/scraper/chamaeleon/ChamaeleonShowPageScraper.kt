package de.norm.events.scraper.chamaeleon

import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.descriptionText
import org.jsoup.nodes.Document

/** What a Chamäleon show page adds: the opening text and the key visual. */
data class ChamaeleonShow(
    val description: String?,
    val imageUrl: String?
) {
    fun applyTo(event: ScrapedEvent): ScrapedEvent = event.copy(description = description ?: event.description, imageUrl = imageUrl ?: event.imageUrl)
}

/**
 * Pure HTML parser for a show page (`/de/shows/<slug>/`). The first `.Text__item` block is the
 * show's own text; the blocks after it are ticket notes and the company's credits.
 */
class ChamaeleonShowPageScraper {
    fun scrape(document: Document): ChamaeleonShow =
        ChamaeleonShow(description(document), document.selectFirst("meta[property=og:image]")?.absUrl("content").blankToNull())

    fun description(document: Document): String? =
        document
            .select(".Text__item")
            .firstOrNull { it.selectFirst("p") != null && it.text().isNotBlank() }
            ?.descriptionText()
            .blankToNull()
}
