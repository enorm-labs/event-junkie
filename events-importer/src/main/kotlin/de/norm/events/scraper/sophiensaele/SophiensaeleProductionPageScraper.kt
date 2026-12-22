package de.norm.events.scraper.sophiensaele

import de.norm.events.event.EventStatus
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.decodeHtmlEntities
import de.norm.events.scraper.endOn
import de.norm.events.scraper.jsonLdEvents
import de.norm.events.scraper.schemaDate
import de.norm.events.scraper.schemaImageUrl
import de.norm.events.scraper.schemaOfferPrices
import de.norm.events.scraper.schemaSoldOut
import de.norm.events.scraper.schemaStatus
import de.norm.events.scraper.schemaTime
import de.norm.events.scraper.stringOrNull
import org.jsoup.nodes.Document
import tools.jackson.databind.JsonNode
import java.math.BigDecimal
import java.time.Duration
import java.time.LocalDateTime
import java.time.format.DateTimeParseException

/** What a Sophiensæle production page adds: the text, the image, the run time, the prices, and each performance's state. */
data class SophiensaeleProduction(
    val description: String?,
    val imageUrl: String?,
    val duration: Duration?,
    val lowestPrice: BigDecimal?,
    val priceNote: String?,
    val performances: Map<LocalDateTime, SophiensaelePerformance>
) {
    /** The page's state for [event]'s own performance wins over the listing's; the listing keeps the schedule. */
    fun applyTo(event: ScrapedEvent): ScrapedEvent {
        val performance = event.startTime?.let { performances[event.eventDate.atTime(it)] }
        val cancelled = performance?.status == EventStatus.CANCELLED.name
        return withPrices(withEnd(event)).copy(
            description = description ?: event.description,
            imageUrl = imageUrl ?: event.imageUrl,
            soldOut = event.soldOut || performance?.soldOut == true,
            status = if (cancelled) EventStatus.CANCELLED.name else event.status
        )
    }

    /** The start plus the run time, and the day it ends on: an end time needs its date. */
    private fun withEnd(event: ScrapedEvent): ScrapedEvent {
        val start = event.startTime ?: return event
        val end = duration?.let { start.plus(it) } ?: return event
        return event.copy(endTime = end, endDate = endOn(event.eventDate, start, end))
    }

    /** A free event keeps no price. */
    private fun withPrices(event: ScrapedEvent): ScrapedEvent =
        if (event.free) event else event.copy(pricePresale = lowestPrice ?: event.pricePresale, priceNote = priceNote ?: event.priceNote)
}

/** One performance as the page's JSON-LD states it. */
data class SophiensaelePerformance(
    val soldOut: Boolean,
    val status: String
)

/**
 * Pure parser for a production page (`/de/stueck/<slug>`, on `sophiensaele.com` or the festival's
 * `tanztage.sophiensaele.com`). Its JSON-LD holds one `TheaterEvent` per performance, with the text,
 * the images, the run time (`duration`), the lowest price and the offer's availability. The sidebar
 * prints the whole price scale after `Ticketpreise` (`10€/15€/20€/25€`). The English page is linked by
 * `hreflang` and has the same shape.
 */
class SophiensaeleProductionPageScraper {
    fun scrape(document: Document): SophiensaeleProduction? {
        val events = document.jsonLdEvents().filter { it.stringOrNull("@type") == THEATER_EVENT }
        val first = events.firstOrNull() ?: return null
        return SophiensaeleProduction(
            description = description(events),
            imageUrl = first.schemaImageUrl(),
            duration = first.stringOrNull("duration")?.let(::parseDuration)?.takeIf { it < MAX_DURATION },
            lowestPrice = events.flatMap { it.schemaOfferPrices() }.filter { it.signum() > 0 }.minOrNull(),
            priceNote = priceScale(document),
            performances = events.mapNotNull(::performance).toMap()
        )
    }

    fun description(document: Document): String? = description(document.jsonLdEvents().filter { it.stringOrNull("@type") == THEATER_EVENT })

    private fun description(events: List<JsonNode>): String? =
        events
            .firstOrNull()
            ?.stringOrNull("description")
            ?.let(::decodeHtmlEntities)
            .blankToNull()

    private fun performance(node: JsonNode): Pair<LocalDateTime, SophiensaelePerformance>? {
        val date = node.schemaDate("startDate") ?: return null
        val time = node.schemaTime("startDate") ?: return null
        return date.atTime(time) to SophiensaelePerformance(node.schemaSoldOut(), node.schemaStatus())
    }

    private fun priceScale(document: Document): String? =
        document
            .select("#stueck-sidebar li")
            .firstOrNull { it.selectFirst("div")?.text() == PRICES_LABEL }
            ?.ownText()
            ?.trim()
            .blankToNull()

    private fun parseDuration(value: String): Duration? =
        try {
            Duration.parse(value)
        } catch (_: DateTimeParseException) {
            null
        }

    private companion object {
        const val THEATER_EVENT = "TheaterEvent"
        const val PRICES_LABEL = "Ticketpreise"

        /** A run time past a day is no evening's length. */
        val MAX_DURATION: Duration = Duration.ofHours(12)
    }
}
