package de.norm.events.scraper.thewall

import de.norm.events.event.EventType
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.cleanEventTitle
import de.norm.events.scraper.jsonLdEvents
import de.norm.events.scraper.parseListing
import de.norm.events.scraper.schemaDate
import de.norm.events.scraper.schemaImageUrl
import de.norm.events.scraper.schemaName
import de.norm.events.scraper.schemaOfferPrices
import de.norm.events.scraper.schemaOffers
import de.norm.events.scraper.schemaStatus
import de.norm.events.scraper.schemaTime
import de.norm.events.scraper.stringOrNull
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import tools.jackson.databind.JsonNode
import java.net.URI

/**
 * Pure parser for one page of The Wall Comedy Club's programme on Spotagig, the ticketing platform
 * that serves the club's site. Every event on a page has a schema.org `Event` JSON-LD block, which
 * is all this reads.
 *
 * - The `startDate` carries `+00:00`, but its clock is Berlin time: the 20:00 show reads
 * `T20:00:00+00:00`. The offset is ignored, as `schemaTime` does.
 * - Each producer enters their own time: Anna Beros' Sunday show states its 17:30 doors, the
 * showcases their start. The one clock is stored as the start.
 * - `url` points at spotagig.eu; the club's own domain serves the same slug under `/events/`.
 * - The club's own productions name it as organizer, and only a guest producer is kept as promoter.
 * - The platform can name `localhost` as the `image` host (#3132). The same path is served from
 * `spotagig.eu`, so the parser puts that host back.
 * - `offers` names the Eventbrite page and its price (events 17748, 17749). A price of `0` is a free
 * reservation for a show paid after it, so it is no price and does not make the show free.
 * - Such a show's text can suggest what to pay: "we recommend 12-15 EUR", "Recommended donation
 * 7-10€". That clause is the price note (event 17748). It starts at the verb, because the words
 * before it can hold "free", which would mark the show as free.
 */
class TheWallEventsPageScraper {
    private val logger = KotlinLogging.logger {}

    fun scrape(
        document: Document,
        baseUrl: String
    ): List<ScrapedEvent> {
        val events = document.jsonLdEvents()
        return events.parseListing(logger, "The Wall event", url = baseUrl) { event ->
            toScrapedEvent(event)
        }
    }

    private fun toScrapedEvent(event: JsonNode): ScrapedEvent? {
        val cleanedTitle = event.schemaName()?.let(::cleanEventTitle) ?: return null
        val title = cleanedTitle.text
        val eventDate = event.schemaDate("startDate") ?: return null
        val slug =
            event
                .stringOrNull("url")
                ?.let { URI(it).path.trimEnd('/').substringAfterLast('/') }
                ?.takeIf { it.isNotBlank() } ?: return null
        val endDate = event.schemaDate("endDate")
        val price = event.schemaOfferPrices().firstOrNull()
        val description = event.stringOrNull("description")
        return ScrapedEvent(
            title = title,
            soldOut = cleanedTitle.soldOut,
            description = description,
            eventType = EventType.COMEDY.name,
            eventDate = eventDate,
            startTime = event.schemaTime("startDate"),
            endDate = endDate,
            endTime = endDate?.let { event.schemaTime("endDate") },
            imageUrl = event.schemaImageUrl()?.let(::withPlatformHost),
            sourceUrl = "$SITE/events/$slug/",
            sourceId = "${EventSource.THE_WALL.sourceIdPrefix}$slug",
            status = event.schemaStatus(),
            ticketUrl = event.schemaOffers().firstNotNullOfOrNull { offer -> offer.stringOrNull("url")?.takeIf { it.startsWith("http") } },
            pricePresale = price?.takeIf { it.signum() > 0 },
            priceNote = description?.takeIf { price?.signum() == 0 }?.let(::suggestedPayment),
            promoters = listOfNotNull(event.path("organizer").stringOrNull("name")?.takeUnless { it.startsWith(HOUSE_ORGANIZER) })
        )
    }

    /** The image URL on the platform's real host when the JSON-LD names `localhost`; otherwise unchanged. */
    private fun withPlatformHost(url: String): String {
        val uri = URI(url)
        return if (uri.host == "localhost") PLATFORM + uri.rawPath + uri.rawQuery?.let { "?$it" }.orEmpty() else url
    }

    /** The clause of [text] that suggests an amount to pay after the show, from its verb to its last amount. */
    private fun suggestedPayment(text: String): String? = SUGGESTED_PAYMENT.find(text)?.value?.replaceFirstChar(Char::uppercaseChar)

    private companion object {
        const val AMOUNT = """(?:€\s*\d+(?:[.,]\d+)?|\d+(?:[.,]\d+)?\s*(?:[-–]\s*\d+(?:[.,]\d+)?\s*)?(?:€|eur\b|euro\b))"""

        val SUGGESTED_PAYMENT =
            Regex("""(?:\bwe\s+)?\b(?:recommend|suggest)(?:ed)?\b[^.!?]*?$AMOUNT(?:[^.!?]*?$AMOUNT)*""", RegexOption.IGNORE_CASE)

        const val SITE = "https://thewallcomedy.com"
        const val PLATFORM = "https://spotagig.eu"
        const val HOUSE_ORGANIZER = "The Wall Comedy"
    }
}
