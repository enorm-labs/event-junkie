package de.norm.events.scraper.labsaal

import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.hasFreeEntryPhrase
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.net.URI

/**
 * Reads the `Preise` line of an event's own page, which the feed leaves out. A free-entry line marks
 * the night free. A line with figures is kept as the note, as written: its tiers carry no label, so
 * none is stored as presale or box office. Null when the page holds no Modern Events Calendar event.
 *
 * A night the feed gives no `Online-Ticket` link for takes the first shop link of the page's text
 * (`Karten über <a href="https://www.eventim.de/…">Eventim</a>`, #6312).
 */
class LabsaalEventPageScraper {
    fun enrich(
        event: ScrapedEvent,
        document: Document
    ): ScrapedEvent? {
        val content = document.selectFirst(".mec-wrap") ?: return null
        val withTicket = if (event.ticketUrl == null) event.copy(ticketUrl = shopLink(content)) else event
        val cost = content.selectFirst("dd.mec-events-event-cost")?.text().blankToNull() ?: return withTicket
        return when {
            hasFreeEntryPhrase(cost) -> withTicket.copy(free = true)
            FIGURE.containsMatchIn(cost) -> withTicket.copy(priceNote = cost, free = false)
            else -> withTicket
        }
    }

    private fun shopLink(content: Element): String? =
        content
            .select(".mec-single-event-description a[href]")
            .map { it.absUrl("href") }
            .firstOrNull { url -> runCatching { URI(url).host }.getOrNull()?.let { SHOP_HOST.containsMatchIn(it) } == true }

    private companion object {
        val FIGURE = Regex("""\d""")

        /** The ticket shops LabSaal's texts link: its own LEO Ticket shop, Eventim and Eventim Light, Reservix, tixforgigs, Eventbrite and pretix. */
        val SHOP_HOST = Regex("""(?:^|\.)(?:leoticket\.de|eventim(?:-light)?\.[a-z]+|reservix\.de|tixforgigs\.com|eventbrite\.[a-z.]+|pretix\.eu)$""")
    }
}
