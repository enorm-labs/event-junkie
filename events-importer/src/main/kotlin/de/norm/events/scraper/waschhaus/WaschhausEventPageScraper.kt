package de.norm.events.scraper.waschhaus

import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.buildArtistsForEventType
import de.norm.events.scraper.descriptionText
import de.norm.events.scraper.hasFreeEntryPhrase
import de.norm.events.scraper.parsePriceValue
import org.jsoup.nodes.Document

/**
 * Reads an event's own page for what the list leaves out: the text, and the `Vorverkauf` and `Abendkasse` facts.
 * A price that opens `Ab` is the cheapest of several tiers, so it is kept as the note. A comedian or an author the list
 * could not bill from the title alone is billed with the text's help. Null when the page holds no Odoo event.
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
        val description = main.selectFirst(".col-lg-7 .card-body > div")?.descriptionText() ?: event.description
        return event.copy(
            description = description,
            artists = event.artists.ifEmpty { buildArtistsForEventType(event.title, event.subtitle, event.eventType, description) },
            pricePresale = presale?.takeUnless { tiered }?.let(::parsePriceValue),
            priceBoxOffice = boxOffice?.takeUnless { tiered }?.let(::parsePriceValue),
            priceNote = if (tiered) listOfNotNull(presale, boxOffice).joinToString(" · ") else null,
            free = listOfNotNull(presale, boxOffice).any(::hasFreeEntryPhrase)
        )
    }

    private companion object {
        val FROM = Regex("""^ab\b""", RegexOption.IGNORE_CASE)
    }
}
