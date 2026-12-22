package de.norm.events.scraper.komoedie

import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.blankToNull
import org.jsoup.nodes.Document

/** What a Komödie production page adds to each of its performances. */
data class KomoedieProduction(
    val description: String?,
    val imageUrl: String?,
    /** The line under the title: `Musikalische Lesung mit …`, or the stage the production plays on. */
    val strapline: String?
) {
    /** The page's text and photo; its strapline types a row whose own billing named no type. */
    fun applyTo(event: ScrapedEvent): ScrapedEvent {
        val type = if (event.typeIsFallback) komoedieEventType(event.title, strapline) else null
        return event.copy(
            description = description ?: event.description,
            imageUrl = imageUrl ?: event.imageUrl,
            eventType = type ?: event.eventType,
            typeIsFallback = event.typeIsFallback && type == null
        )
    }
}

/**
 * Pure HTML parser for a production page (`/produktionen/<slug>.html`), which every performance of
 * the production shares. A slider of photos opens it, then the title (`h1`) and a strapline (`h2`).
 * The text is the left column's paragraphs, at any depth (some sit in a `div.row`), up to its first
 * heading (`Pressestimmen`); the right column holds the cast and the dates.
 */
class KomoedieProductionPageScraper {
    fun scrape(document: Document): KomoedieProduction? {
        val title = document.selectFirst("#main h1") ?: return null
        val strapline =
            title
                .nextElementSibling()
                ?.takeIf { it.tagName() == "h2" }
                ?.text()
                ?.blankToNull()
                ?.takeUnless { STAGE_LINE.matches(it) }
        return KomoedieProduction(
            description = description(document),
            imageUrl = document.selectFirst("#headerSlider img[src]")?.absUrl("src")?.blankToNull(),
            strapline = strapline
        )
    }

    private fun description(document: Document): String? =
        document
            .selectFirst("#main .grid2 > .grid2col")
            ?.select("p, h2")
            ?.takeWhile { it.tagName() != "h2" }
            ?.filter { it.tagName() == "p" }
            ?.mapNotNull { it.text().blankToNull() }
            ?.joinToString("\n\n")
            ?.blankToNull()

    private companion object {
        /** `in der Komödie am Kurfürstendamm`, `im Ernst-Reuter-Saal`: where it plays, not what it is. */
        val STAGE_LINE = Regex("""(?i)^(?:in der|im|in)\s.*""")
    }
}
