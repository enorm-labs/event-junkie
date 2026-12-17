package de.norm.events.scraper.bigfeeling

import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.buildArtistsForEventType
import de.norm.events.scraper.descriptionText
import de.norm.events.scraper.parsePriceValue
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.time.LocalTime

/**
 * Reads an event's own page on the hall's site for the doors time, the price, the subtitle, the text and the ticket shop.
 *
 * - `Einlass` prints a bare clock (`18:30`).
 * - `Ticketpreise ab 100,00 €` is the cheapest tier, so it is the presale price and the note keeps the `ab`.
 * - A page that sells its own tickets lists them on itself, and the row's ticket link is the page. Any other page links an
 *   outside shop (`Tickets & Infos (extern)`).
 * - A sold-out night prints a `p.badge` reading `Ausverkauft` under the title (#6749). It adds to the card title's sold-out
 *   suffix, never clears it.
 *
 * - The acts are the ones the text lists, one per line ([listedActs]), a party's DJs too. Else the title bills them,
 *   unless it names a production ([namesAProduction]).
 *
 * The page's JSON-LD repeats the card's date and text, so it is not read. Null when the page holds no event.
 */
class BigFeelingEventPageScraper {
    fun enrich(
        event: ScrapedEvent,
        document: Document
    ): ScrapedEvent? {
        val content = document.selectFirst(CONTENT) ?: return null
        val subtitle = content.selectFirst(SUBTITLE)?.text().blankToNull()
        val description = content.selectFirst(DESCRIPTION)?.descriptionText().blankToNull()
        val price = content.selectFirst(PRICE)?.text()?.let(::parsePriceValue)
        return event.copy(
            subtitle = subtitle ?: event.subtitle,
            description = description ?: event.description,
            doorsTime =
                content
                    .selectFirst(DOORS)
                    ?.text()
                    ?.trim()
                    ?.let { runCatching { LocalTime.parse(it) }.getOrNull() } ?: event.doorsTime,
            pricePresale = price ?: event.pricePresale,
            priceNote = price?.let { "ab ${content.selectFirst(PRICE)?.text()?.trim()}" } ?: event.priceNote,
            ticketUrl = ticketUrlOf(content, event) ?: event.ticketUrl,
            soldOut = event.soldOut || content.select(BADGE).any { it.text().trim().equals(SOLD_OUT, ignoreCase = true) },
            artists = artistsOf(event, subtitle, description)
        )
    }

    /** The acts the text lists, or the title's; a production's title bills nobody ([namesAProduction]). */
    private fun artistsOf(
        event: ScrapedEvent,
        subtitle: String?,
        description: String?
    ) = listedActs(description).ifEmpty {
        if (namesAProduction(event.title)) emptyList() else buildArtistsForEventType(bigFeelingBilling(event.title), subtitle, event.eventType, description)
    }

    private fun ticketUrlOf(
        content: Element,
        event: ScrapedEvent
    ): String? =
        content.selectFirst(SHOP_LINK)?.absUrl("href")?.takeIf { it.startsWith("http") }
            ?: event.sourceUrl.takeIf { content.selectFirst(OWN_TICKETS) != null }

    private companion object {
        const val CONTENT = "article.bf-event-detail, .bf-event-detail"
        const val SUBTITLE = ".bf-event-detail__subtitle .bf-event__subtitle"
        const val DESCRIPTION = ".bf-event-detail__description .bf-event__body"
        const val DOORS = ".bf-event-detail__info .bf-event__entrytime"
        const val PRICE = ".bf-event-detail__price strong"
        const val SHOP_LINK = ".bf-event__ticket-shop-link a[href]"
        const val OWN_TICKETS = ".bf-event-detail__tickets .event-ticket"
        const val BADGE = ".bf-event-detail__title ~ p.badge"
        const val SOLD_OUT = "Ausverkauft"
    }
}
