package de.norm.events.scraper.berlinerensemble

import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.descriptionText
import org.jsoup.nodes.Document

/** What a Berliner Ensemble production page adds: the opening text and the key visual. */
data class BerlinerEnsembleProduction(
    val description: String?,
    val imageUrl: String?
) {
    fun applyTo(event: ScrapedEvent): ScrapedEvent = event.copy(description = description ?: event.description, imageUrl = imageUrl ?: event.imageUrl)
}

/**
 * Pure HTML parser for a production page (`/inszenierung/<slug>`). The first text in the
 * description panel is the production's own text; the magazine teasers below it are not.
 */
class BerlinerEnsembleProductionPageScraper {
    fun scrape(document: Document): BerlinerEnsembleProduction =
        BerlinerEnsembleProduction(description(document), document.selectFirst("meta[property=og:image]")?.absUrl("content").blankToNull())

    fun description(document: Document): String? =
        document
            .selectFirst(".s-description-toggle__panel .s-text-long")
            ?.descriptionText()
            .blankToNull()
}
