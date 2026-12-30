package de.norm.events.scraper.zurklappe

import de.norm.events.event.EventType
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.SCRAPER_JSON
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.dateOrNull
import de.norm.events.scraper.endOn
import de.norm.events.scraper.flightStringOrNull
import de.norm.events.scraper.jsonArrayAt
import de.norm.events.scraper.nextFlightPayload
import de.norm.events.scraper.parseGermanDate
import de.norm.events.scraper.parseTime
import de.norm.events.scraper.resolveUrl
import de.norm.events.scraper.stringOrNull
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import tools.jackson.databind.JsonNode
import java.time.Instant

private const val EVENTS_KEY = "events"

/** What the page renders in place of the list when the venue has no dates; the payload then has no [EVENTS_KEY]. */
private const val EMPTY_STATE_TEXT = "No upcoming events."

private val RA_EVENT = Regex("""^https://(?:[a-z]{2}\.)?ra\.co/events/\d+""")

/**
 * Pure parser for Zur Klappe's programme, read from the Next.js flight payload of `/events`. The
 * cards print `SAT, 03 OCT` with no year, while the payload holds `date` as `DD.MM.YYYY`, the
 * times, the DJs and the links, among them RA's — so the payload is the source (ADR-007 §"Prefer a JSON / API
 * Source"). The first `events` array is the upcoming list; the past list renders from other props.
 */
class ZurKlappeOverviewPageScraper {
    private val logger = KotlinLogging.logger {}

    fun scrape(
        document: Document,
        baseUrl: String
    ): List<ScrapedEvent> {
        val events = jsonArrayAt(nextFlightPayload(document), EVENTS_KEY)
        if (events == null) {
            if (document.select("p").any { it.text() == EMPTY_STATE_TEXT }) {
                logger.info { "Zur Klappe lists no upcoming events" }
            } else {
                logger.warn { "No events array in Zur Klappe's flight payload" }
            }
            return emptyList()
        }
        return SCRAPER_JSON.readTree(events).mapNotNull { toScrapedEvent(it, baseUrl) }
    }

    private fun toScrapedEvent(
        node: JsonNode,
        baseUrl: String
    ): ScrapedEvent? {
        val slug = node.flightStringOrNull("slug") ?: return null
        // A password-protected night is on the list but not open to the public.
        if (node.path("isPrivate").asBoolean(false)) return skip(slug, "private event")
        val title = node.flightStringOrNull("title") ?: return skip(slug, "no title")
        val date = parseGermanDate(node.flightStringOrNull("date")) ?: return skip(slug, "no usable date")
        val start = parseTime(node.flightStringOrNull("time"))
        val end = parseTime(node.flightStringOrNull("endTime"))

        return ScrapedEvent(
            title = title,
            description = node.flightStringOrNull("description"),
            eventType = EventType.PARTY.name,
            eventDate = date,
            startTime = start,
            endDate = end?.let { endOn(date, start, it) },
            endTime = end,
            imageUrl = node.flightStringOrNull("coverImage")?.takeIf { it.startsWith("http") },
            sourceUrl = resolveUrl(baseUrl, "/events/$slug"),
            sourceId = "${EventSource.ZUR_KLAPPE.sourceIdPrefix}$slug",
            ticketUrl = raLink(node),
            artists = node.path("djs").mapNotNull(::toArtist)
        )
    }

    /** One slot of the running order. A `b2b` slot stays whole here, and the import boundary splits it with its times. */
    private fun toArtist(dj: JsonNode): ScrapedArtist? =
        dj.stringOrNull("name")?.let { name ->
            ScrapedArtist(name = name, setStart = instantOrNull(dj, "startsAt"), setEnd = instantOrNull(dj, "endsAt"))
        }

    private fun instantOrNull(
        node: JsonNode,
        field: String
    ): Instant? = node.flightStringOrNull(field)?.let { dateOrNull { Instant.parse(it) } }

    /**
     * The first RA event URL of the night's `links`, each a URL or an object holding one under `url`, else the older
     * `raLink` field (#6312).
     */
    private fun raLink(node: JsonNode): String? =
        node
            .path("links")
            .mapNotNull { link -> (if (link.isString) link.asString() else link.stringOrNull("url"))?.trim() }
            .firstOrNull { RA_EVENT.containsMatchIn(it) }
            ?: node.flightStringOrNull("raLink")?.takeIf { it.startsWith("http") }

    private fun skip(
        slug: String,
        reason: String
    ): ScrapedEvent? {
        logger.warn { "Skipping Zur Klappe event $slug: $reason" }
        return null
    }
}
