package de.norm.events.scraper.wabe

import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.writeMarkup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

/**
 * Parser for a WABE event page (`/okt-2026/3/`): the prose paragraphs as the description and the
 * `Tickets online kaufen` button as the ticket link. The page repeats the date, billing and prices
 * of the month page, which stays the source for those. The house notices every page carries (the
 * stairs, the box office, reservations) are left out.
 *
 * The description keeps its bold and italic (#6023): the house sets a show's name in italic in the prose (`In seinem
 * Programm _Bonsoir la Musique!_ singt …`). Nothing in the scraper reads it.
 */
class WabeEventPageScraper(
    private val keepMarkup: Boolean = true
) {
    fun scrape(
        event: ScrapedEvent,
        document: Document
    ): ScrapedEvent? {
        val content = document.selectFirst("#content_area") ?: return null
        val description = description(content.select(".j-text p"))
        val ticketUrl =
            content
                .select("a.j-calltoaction-link[href^=http]")
                .firstOrNull { it.text().contains("ticket", ignoreCase = true) }
                ?.attr("href")
                ?.replace(GOOGLE_LINKER, "")
        if (description == null && ticketUrl == null) return null
        return event.copy(description = description ?: event.description, ticketUrl = ticketUrl ?: event.ticketUrl)
    }

    /** The prose paragraphs, with their bold and italic where [keepMarkup]; the length, notice and repeat checks read the plain words. */
    private fun description(paragraphs: List<Element>): String? =
        paragraphs
            .map { it.text().nbspToSpace() to it }
            .filter { (plain, _) -> plain.length >= MIN_PROSE_LENGTH && !HOUSE_NOTICE.containsMatchIn(plain) }
            .distinctBy { (plain, _) -> plain }
            .joinToString("\n\n") { (plain, paragraph) -> if (keepMarkup) paragraph.markedText() else plain }
            .ifEmpty { null }

    private fun Element.markedText() = clone().also { it.writeMarkup() }.text().nbspToSpace()

    private fun String.nbspToSpace() = replace('\u00A0', ' ').trim()

    private companion object {
        /** Shorter paragraphs are the page's labels and cast lines, not prose. */
        const val MIN_PROSE_LENGTH = 100

        /** The `_gl` parameter Google's cross-domain linker appends to some ticket links. */
        val GOOGLE_LINKER = Regex("""[?&]_gl=[^&]*""")

        val HOUSE_NOTICE = Regex("""barrierefrei|abendkasse|kartenreservierung|preisgestaltung|kultureinrichtung|cookie""", RegexOption.IGNORE_CASE)
    }
}
