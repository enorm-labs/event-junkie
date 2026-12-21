package de.norm.events.scraper.deutschestheater

import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.descriptionText
import org.jsoup.nodes.Document

/** What a Deutsches Theater production page adds to its performances: the text and the header image. */
data class DeutschesTheaterProduction(
    val description: String?,
    val imageUrl: String?
)

/**
 * Pure HTML parser for a production page (`/programm/produktionen/<slug>`). The text is the `Inhalt`
 * block, less the theme tags above it. The running time, the cast and the press quotes are blocks of
 * their own and are not read. A header that plays a video has its still as the `poster`.
 */
class DeutschesTheaterProductionPageScraper {
    fun scrape(document: Document): DeutschesTheaterProduction? {
        val description = description(document)
        val header = document.selectFirst(".module-header--with-image")
        val image =
            (header?.selectFirst("img[data-src]")?.absUrl("data-src") ?: header?.selectFirst("video[poster]")?.absUrl("poster")).blankToNull()
        return DeutschesTheaterProduction(description, image).takeIf { description != null || image != null }
    }

    private fun description(document: Document): String? {
        val text = document.selectFirst("#production-play .module-text__inner--right")?.clone() ?: return null
        text.select("ul.list--tags").remove()
        return text.descriptionText()
    }
}
