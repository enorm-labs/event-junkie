package de.norm.events.scraper.neukoellneroper

import de.norm.events.event.EventType
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.selectWithSelf
import org.jsoup.Jsoup
import org.jsoup.nodes.Document

/** What a Neuköllner Oper production page adds to each of its performances. */
data class NeukoellnerOperProduction(
    val description: String?,
    val imageUrl: String?,
    /** The first line under the title: `Ein Weihnachtskonzert`, `Eine Fachtagung zur …`. */
    val strapline: String?
) {
    /**
     * The page's text, photo and strapline, and the type the strapline names. A conference for
     * theatre makers is dropped: it is a professional meeting, not a performance.
     */
    fun applyTo(event: ScrapedEvent): ScrapedEvent? {
        if (strapline != null && CONFERENCE.containsMatchIn(strapline)) return null
        val concert = strapline != null && CONCERT.containsMatchIn(strapline)
        return event.copy(
            subtitle = strapline ?: event.subtitle,
            description = description ?: event.description,
            imageUrl = imageUrl ?: event.imageUrl,
            eventType = if (concert) EventType.CONCERT.name else event.eventType,
            typeIsFallback = event.typeIsFallback && !concert && strapline == null
        )
    }

    private companion object {
        val CONFERENCE = Regex("""(?i)\b(?:fach)?tagung\b|\bsymposium\b|\bworkshop\b""")
        val CONCERT = Regex("""(?i)konzert""")
    }
}

/**
 * Pure HTML parser for a production page (`/performance/<slug>/`), which every performance of the
 * production shares, as its English twin under `/en/` does. The header holds the title and a
 * strapline whose later lines give the run (`Vom 28. Januar bis 4. März 2027`). The text is the
 * paragraphs of `.entry-content` up to the first spacer, some inside a `wp-block-group`; the
 * credits, the language and the sponsors follow it. The house names no category and no price: the shop sells every ticket.
 */
class NeukoellnerOperProductionPageScraper {
    fun scrape(document: Document): NeukoellnerOperProduction? {
        val content = document.selectFirst("article .entry-content") ?: return null
        val strapline =
            document
                .selectFirst("article .entry-header h2.entry-subtitle")
                ?.html()
                ?.split(BREAK)
                ?.firstNotNullOfOrNull { Jsoup.parse(it).text().blankToNull() }
        return NeukoellnerOperProduction(
            description = description(document),
            imageUrl = content.selectFirst("figure.wp-block-image img[src]")?.absUrl("src")?.blankToNull(),
            strapline = strapline
        )
    }

    fun description(document: Document): String? =
        document
            .selectFirst("article .entry-content")
            ?.children()
            ?.takeWhile { !it.hasClass("wp-block-spacer") && !it.hasClass("wp-block-accordion-widget") }
            ?.flatMap { it.selectWithSelf("p") }
            ?.mapNotNull { it.text().blankToNull() }
            ?.joinToString("\n\n")
            ?.blankToNull()

    private companion object {
        val BREAK = Regex("""<br\s*/?>""", RegexOption.IGNORE_CASE)
    }
}
