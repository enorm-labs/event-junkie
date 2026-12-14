package de.norm.events.scraper.hansottotheater

import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.descriptionText
import org.jsoup.nodes.Document

/** What a Hans Otto Theater production page adds to its performances: the text and the hero image. */
data class HansOttoTheaterProduction(
    val description: String?,
    val imageUrl: String?
)

/**
 * Pure HTML parser for a performance page (`/spielplan/monatsplan/<production>/<id>/`), which shows
 * the production, so every performance of it reads the same. The text is the `.richtext` blocks
 * before the dates (`.nextperformances`); the press and audience quotes after them are not the
 * house's text.
 */
class HansOttoTheaterProductionPageScraper {
    fun scrape(document: Document): HansOttoTheaterProduction? {
        val main = document.selectFirst("main") ?: return null
        val description =
            main
                .select(".richtext, .nextperformances")
                .takeWhile { !it.hasClass("nextperformances") }
                .mapNotNull { it.descriptionText() }
                .joinToString("\n\n")
                .blankToNull()
        val image = main.selectFirst(".hero__image[data-image-url]")?.absUrl("data-image-url")?.blankToNull()
        return HansOttoTheaterProduction(description, image).takeIf { description != null || image != null }
    }
}
