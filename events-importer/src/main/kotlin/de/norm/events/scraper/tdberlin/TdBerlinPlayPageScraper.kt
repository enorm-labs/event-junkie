package de.norm.events.scraper.tdberlin

import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.descriptionText
import de.norm.events.scraper.euroAmounts
import de.norm.events.scraper.jsonLdEvents
import de.norm.events.scraper.schemaDate
import de.norm.events.scraper.schemaImageUrl
import de.norm.events.scraper.schemaSoldOut
import de.norm.events.scraper.schemaStatus
import de.norm.events.scraper.schemaTime
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import tools.jackson.databind.JsonNode

/** What a TD Berlin play page adds to its performances: the text, the photo, the prices and each performance's own state. */
data class TdBerlinPlay(
    val description: String?,
    val imageUrl: String?,
    val prices: String?,
    val performances: List<JsonNode>
) {
    /**
     * A film that plays in the foyer before and after another play's performances belongs to that evening, and is no
     * event of its own (events 22664, 22666 and 22668).
     */
    val isFoyerCompanion: Boolean get() = description != null && FOYER_COMPANION.containsMatchIn(description)

    fun applyTo(event: ScrapedEvent): ScrapedEvent {
        val amounts = euroAmounts(prices)
        val performance = performances.firstOrNull { it.schemaDate("startDate") == event.eventDate && it.schemaTime("startDate") == event.startTime }
        return event.copy(
            description = description,
            imageUrl = imageUrl ?: event.imageUrl,
            pricePresale = amounts.minOrNull(),
            priceNote = prices?.takeIf { amounts.size > 1 },
            ticketUrl =
                performance
                    ?.path("offers")
                    ?.path("url")
                    ?.asString("")
                    .blankToNull() ?: event.ticketUrl,
            soldOut = performance?.schemaSoldOut() ?: event.soldOut,
            status = performance?.schemaStatus() ?: event.status,
            statusStated = performance?.has("eventStatus") == true
        )
    }

    private companion object {
        /** `zeigen wir den Kurzfilm vor und nach den Vorstellungen von AUF ALLEN VIEREN im Foyer`. */
        val FOYER_COMPANION = Regex("""(?iu)\bvor und nach (?:den|der) Vorstellung(?:en)? von [^.!?]{1,80}?\s(?:im|in unserem) Foyer\b""")
    }
}

/**
 * Pure HTML parser for a play page (`/stuecke/<slug>`). The text is the `.prose` paragraphs before
 * the rule that opens the credits. The `Kartenpreise` line names the prices, often a sliding scale
 * (`25€ / 20€ / 15€ / 10€`). A JSON-LD `TheaterEvent` per performance carries its photo, shop link,
 * availability and status, matched to a feed row by its start.
 */
class TdBerlinPlayPageScraper {
    fun scrape(document: Document): TdBerlinPlay? {
        val prose = document.selectFirst("main .prose") ?: return null
        val performances = document.jsonLdEvents()
        return TdBerlinPlay(
            description = description(prose),
            imageUrl = performances.firstNotNullOfOrNull { it.schemaImageUrl() },
            prices =
                prose
                    .selectFirst("p:contains(Kartenpreise)")
                    ?.text()
                    ?.substringAfter("Kartenpreise")
                    ?.trim()
                    .blankToNull(),
            performances = performances
        )
    }

    private fun description(prose: Element): String? {
        val text = prose.clone()
        text.select(":scope > hr ~ *, :scope > hr").remove()
        return text.descriptionText()
    }
}
