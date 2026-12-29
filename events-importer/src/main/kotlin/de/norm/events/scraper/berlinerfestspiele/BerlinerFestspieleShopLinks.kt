package de.norm.events.scraper.berlinerfestspiele

import de.norm.events.scraper.jsonLdEvents
import de.norm.events.scraper.parseOffsetToBerlin
import de.norm.events.scraper.schemaOffers
import de.norm.events.scraper.stringOrNull
import org.jsoup.nodes.Document
import java.time.Instant

/**
 * The house shop's link per date, from a Berliner Festspiele page's JSON-LD `offers.url`
 * (`https://tickets.kbb.eu/kbb.webshop/webticket/shop?event=16491&language=de`). A free date's offer has an empty `url`, so it has no link.
 */
internal class BerlinerFestspieleShopLinks(
    document: Document
) {
    private val links: List<ShopLink> =
        document.jsonLdEvents().flatMap { node ->
            val start = node.stringOrNull("startDate").parseOffsetToBerlin()?.toInstant()
            node.schemaOffers().mapNotNull { offer -> offer.stringOrNull("url")?.takeIf { it.startsWith("https://") }?.let { ShopLink(start, it) } }
        }

    /** The link whose `event=` id is the date's [ticketId] (the payload's `eventimTicketId`), else the one for the date's [start]. */
    fun forDate(
        ticketId: String?,
        start: Instant
    ): String? {
        val byId = ticketId?.let { id -> links.firstOrNull { SHOP_EVENT.find(it.url)?.groupValues?.get(1) == id } }
        return (byId ?: links.firstOrNull { it.start == start })?.url
    }

    private data class ShopLink(
        val start: Instant?,
        val url: String
    )

    private companion object {
        val SHOP_EVENT = Regex("""[?&]event=(\d+)""")
    }
}
