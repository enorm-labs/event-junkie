package de.norm.events.scraper.apostelpaulus

import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.descriptionText
import de.norm.events.scraper.isTicketShop
import org.jsoup.nodes.Document

/**
 * Pure parser for an event's page on the parish site, which the widget truncates the text of. The text is
 * `.cd-description`. A `Veranstalter: <name>` line credits the promoter, and the first link to a ticket shop
 * is the ticket URL. Null when the page has no text.
 */
class ApostelPaulusKircheEventPageScraper {
    fun scrape(
        event: ScrapedEvent,
        document: Document
    ): ScrapedEvent? {
        val text = document.selectFirst(".cd-description") ?: return null
        val description = text.descriptionText() ?: return null
        val promoter =
            PROMOTER_LINE
                .find(description)
                ?.groupValues
                ?.get(1)
                ?.trim()
                ?.blankToNull()
        val ticketUrl = text.select("a[href]").map { it.absUrl("href") }.firstOrNull { isTicketShop(it, TICKET_SHOPS) }
        return event.copy(
            description = description,
            promoters = listOfNotNull(promoter),
            ticketUrl = ticketUrl ?: event.ticketUrl
        )
    }

    private companion object {
        val PROMOTER_LINE = Regex("""^Veranstalter(?:in)?:\s*(.+)$""", RegexOption.MULTILINE)

        /** The shops the parish's guest promoters sell through. */
        val TICKET_SHOPS = setOf("feverup.com", "eventim.de", "eventim-light.com", "reservix.de")
    }
}
