package de.norm.events.scraper.waschhaus

import de.norm.events.common.stripMarkupOrNull
import de.norm.events.event.EventType
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.buildArtistsForEventType
import de.norm.events.scraper.descriptionText
import de.norm.events.scraper.hasFreeEntryPhrase
import de.norm.events.scraper.parsePriceValue
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.TextNode
import java.net.URI

/**
 * Reads an event's own page for what the list leaves out: the text, and the `Vorverkauf` and `Abendkasse` facts.
 * A free night states `Eintritt frei` in one of them or in its own `Eintritt` fact (the `Weihnachtssingen`).
 * A price that opens `Ab` is the cheapest of several tiers: it is stored as the price, read as a "from" figure, and both
 * facts are kept as the note (#2083, #6794). A comedian or an author the list
 * could not bill from the title alone is billed with the text's help. Null when the page holds no Odoo event.
 *
 * The text keeps its bold. Its editor writes a blank line as a `div` that holds only a `br`, which is a paragraph break
 * (event 17909). The `Präsentiert von` credit and the logos after it leave the text: a logo that links one of
 * [PRESENTER_HOSTS] credits that promoter, and a radio station's is a media partner's (event 17919).
 * A concert whose subtitle lists its lineup bills it ([subtitleLineup]), and a comedy night subtitled with its
 * programme in quotes bills the title ([programmeComedian]).
 *
 * A night the list links to no outside shop, and whose page sells an in-stock ticket above 0 € in its own
 * registration modal, takes the page itself as the ticket link (#7431). Every priced page carries that modal, so an
 * outside link from the list always wins. A free night's modal lists no price and gets no link.
 */
class WaschhausEventPageScraper {
    fun enrich(
        event: ScrapedEvent,
        document: Document
    ): ScrapedEvent? {
        val main = document.selectFirst("#o_wevent_event_main") ?: return null
        val facts = main.select(".o_wevent_fact").associate { it.child(0).text().trimEnd(':') to it.child(1).text() }
        val presale = facts["Vorverkauf"].blankToNull()
        val boxOffice = facts["Abendkasse"].blankToNull()
        val tiered = listOfNotNull(presale, boxOffice).any { FROM.containsMatchIn(it) }
        val body = main.selectFirst(".col-lg-7 .card-body > div")?.clone()
        val presenters = body?.let(::cutPresenterCredit).orEmpty()
        body?.select("div")?.filter(::isBlankLine)?.forEach { it.replaceWith(Element("p")) }
        val description = body?.descriptionText(keepMarkup = true) ?: event.description
        val plain = stripMarkupOrNull(description)
        return event.copy(
            description = description,
            artists =
                event.artists
                    .ifEmpty { buildArtistsForEventType(event.title, event.subtitle, event.eventType, plain) }
                    .ifEmpty { if (event.eventType in CONCERT_TYPES) subtitleLineup(event.subtitle, plain) else emptyList() }
                    .ifEmpty { programmeComedian(event.title, event.subtitle, event.eventType) },
            promoters = event.promoters.ifEmpty { presenters.keys.toList() },
            promoterWebsites = event.promoterWebsites.ifEmpty { presenters },
            pricePresale = presale?.let(::parsePriceValue),
            priceBoxOffice = boxOffice?.let(::parsePriceValue),
            priceNote = if (tiered) listOfNotNull(presale, boxOffice).joinToString(" · ") else null,
            free = listOfNotNull(presale, boxOffice, facts["Eintritt"]).any(::hasFreeEntryPhrase),
            ticketUrl = event.ticketUrl ?: event.sourceUrl.takeIf { !event.soldOut && sellsOwnTicket(document) }
        )
    }

    /** The registration modal lists a ticket priced above 0 whose row is `InStock`. */
    private fun sellsOwnTicket(document: Document): Boolean =
        document.select("#o_wevent_tickets [itemprop=price]").any { price ->
            val row = price.parents().firstOrNull { it.selectFirst("link[itemprop=availability]") != null }
            (price.text().toBigDecimalOrNull()?.signum() ?: 0) > 0 &&
                row?.selectFirst("link[itemprop=availability]")?.attr("content")?.endsWith("/InStock") == true
        }

    /**
     * Removes each block of [body] that opens `Präsentiert von`, with the blank and logo blocks after it.
     * Returns the promoters their links name by [PRESENTER_HOSTS], each with its site.
     */
    private fun cutPresenterCredit(body: Element): Map<String, String> {
        val links = mutableListOf<String>()
        body.children().filter { PRESENTED_BY.containsMatchIn(it.text()) }.forEach { credit ->
            var block: Element? = credit
            while (block != null && (block === credit || block.text().isBlank())) {
                links += block.select("a[href]").map { it.attr("href") }
                val next = block.nextElementSibling()
                block.remove()
                block = next
            }
        }
        return links
            .mapNotNull { href -> runCatching { URI(href).host }.getOrNull()?.removePrefix("www.") }
            .mapNotNull { host -> PRESENTER_HOSTS[host]?.let { it to "https://$host/" } }
            .toMap()
    }

    /** A `div` that holds only line breaks: `<div><br></div>`. */
    private fun isBlankLine(div: Element): Boolean =
        div.childNodes().isNotEmpty() &&
            div.childNodes().all { (it is TextNode && it.isBlank) || (it is Element && it.tagName() == "br") }

    private companion object {
        val FROM = Regex("""^ab\b""", RegexOption.IGNORE_CASE)
        val PRESENTED_BY = Regex("""^präsentiert\s+von\b""", RegexOption.IGNORE_CASE)
        val CONCERT_TYPES = setOf(EventType.CONCERT.name, EventType.FESTIVAL.name)
    }
}
