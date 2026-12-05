package de.norm.events.scraper.hausderstatistik

import de.norm.events.scraper.DOORS_LABELS
import de.norm.events.scraper.START_LABELS
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.hasFreeEntryPhrase
import de.norm.events.scraper.imgSrcAt
import de.norm.events.scraper.labelledClock
import de.norm.events.scraper.parsePriceValue
import org.jsoup.nodes.Document

/**
 * Parser for a Haus der Statistik event page (`/event/<slug>/`): the excerpt and the paragraphs
 * below it as the description, a `Doors: 19:00 | Show: 20:00` line as the two times, the
 * `Ticket/Kostenbeteiligung` cell as the price and the full-size picture. A cell that is only a figure (`15`) is the
 * presale price, and any other cell (`freier Eintritt`) is the price note. A page with no price cell can name free entry in its text
 * (`Eintritt frei, Spenden willkommen`). The listing's time span opens at the doors,
 * so a stated show time replaces its start.
 *
 * The text stays plain on purpose (#6023): its bold and italic is layout, labels (`**WANN** Samstag, …`, `**Bands**`),
 * date and time figures (`**12. Dezember**, ab **18 Uhr**`) and a film's credit line set in italic.
 */
class HausDerStatistikEventPageScraper {
    fun scrape(
        event: ScrapedEvent,
        document: Document
    ): ScrapedEvent? {
        val content = document.selectFirst("article.event .entry-content .column.is-8") ?: return null
        val paragraphs =
            content
                .select(".entry-excerpt p, > p")
                .mapNotNull { it.text().blankToNull() }
                .distinct()
        val text = paragraphs.joinToString("\n\n").blankToNull()
        val priceCell = document.sidebarCell("Ticket/Kostenbeteiligung")
        val price = priceCell?.let { BARE_FIGURE.matchEntire(it) }?.let { parsePriceValue("${it.groupValues[1]} €") }
        return event.copy(
            description = text ?: event.description,
            doorsTime = labelledClock(text, DOORS_LABELS),
            startTime = labelledClock(text, START_LABELS) ?: event.startTime,
            pricePresale = price ?: event.pricePresale,
            priceNote = priceCell.takeIf { price == null },
            free = event.free || (priceCell == null && hasFreeEntryPhrase(text)),
            imageUrl = content.imgSrcAt("figure img") ?: event.imageUrl
        )
    }

    /** The text of the sidebar paragraph that a bold [label] opens, without the label. */
    private fun Document.sidebarCell(label: String): String? =
        select("article.event .entry-content .column.is-4 > p")
            .firstOrNull { it.selectFirst("strong")?.text() == label }
            ?.let { paragraph -> paragraph.text().removePrefix(label).blankToNull() }

    private companion object {
        /** The whole cell is one amount, with or without its currency. */
        val BARE_FIGURE = Regex("""(\d+(?:[.,]\d{1,2})?)\s*(?:€|euro|eur)?""", RegexOption.IGNORE_CASE)
    }
}
