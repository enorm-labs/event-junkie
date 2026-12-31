package de.norm.events.scraper.schaubuehne

import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.descriptionText
import de.norm.events.scraper.ogImageUrl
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
 *
 * A production without a photo yet has an empty `og:image` (#7838), and a new one can lack its text too. Such a page
 * still counts as read, so the import clears what an earlier run stored. Only a page without an `h1` yields nothing.
 */
class SchaubuehneProductionPageScraper {
    fun scrape(document: Document): SchaubuehneProduction? {
        if (document.selectFirst("h1") == null) return null
        return SchaubuehneProduction(description(document), document.ogImageUrl())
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
