package de.norm.events.scraper.gorki

import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.descriptionText
import org.jsoup.nodes.Document

/** What a Gorki production page adds to its dates: the text and the header image. */
data class GorkiProduction(
    val description: String?,
    val imageUrl: String?
) {
    fun applyTo(event: ScrapedEvent): ScrapedEvent = event.copy(description = description ?: event.description, imageUrl = imageUrl ?: event.imageUrl)
}

/**
 * Pure HTML parser for a production page (`/de/<slug>`). The text is the prose block under the
 * header. The credits, the gallery and the date list below it are not read.
 */
class GorkiProductionPageScraper {
    fun scrape(document: Document): GorkiProduction? {
        val description = description(document)
        val image = document.selectFirst("img[class*=__heroImage][src]")?.absUrl("src").blankToNull()
        return GorkiProduction(description, image).takeIf { description != null || image != null }
    }

    fun description(document: Document): String? = document.selectFirst("div[class*=__prose]")?.descriptionText()
}
