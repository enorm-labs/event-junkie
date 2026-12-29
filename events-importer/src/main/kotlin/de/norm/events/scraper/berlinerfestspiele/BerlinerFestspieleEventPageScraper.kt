package de.norm.events.scraper.berlinerfestspiele

import de.norm.events.event.EventType
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.SCRAPER_JSON
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.balancedJsonAt
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.buildArtistsForEventType
import de.norm.events.scraper.detectFree
import de.norm.events.scraper.flightStringOrNull
import de.norm.events.scraper.flightText
import de.norm.events.scraper.nextFlightPayload
import de.norm.events.scraper.parseOffsetToBerlin
import de.norm.events.scraper.readTreeOrNull
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import tools.jackson.databind.JsonNode
import java.math.BigDecimal

/**
 * One Berliner Festspiele event page to its performances. The page's flight payload holds a `bfs:event` node: the title,
 * a `form` label, a schema.org-style `eventType`, the entry text and one `times` entry per performance. Its `location` is a
 * `bfs:location` node, inline or referenced by id. Only a performance at the Haus der Berliner Festspiele is kept (ADR-043
 * rule 1): another room's own source is the authority there.
 *
 * The ticket link is the event's `externTicketLink`. Without one, it is the house shop's link for the date, from the page's
 * JSON-LD `offers.url`. A free date has an empty offer and keeps no link.
 */
class BerlinerFestspieleEventPageScraper {
    private val logger = KotlinLogging.logger {}

    fun scrape(
        document: Document,
        page: BerlinerFestspieleEventPage
    ): List<ScrapedEvent> {
        val payload = nextFlightPayload(document)
        val event = eventNode(payload)
        if (event == null) {
            logger.debug { "No bfs:event on ${page.url}, not an event page" }
            return emptyList()
        }
        val title = event.flightStringOrNull("title")?.let(::plainText)
        val location = location(payload, event)
        val type = eventType(event, page.section)
        return when {
            title == null -> {
                logger.warn { "Berliner Festspiele event on ${page.url} has no title, skipping" }
                emptyList()
            }

            location?.stringOrNullText("searchName") != HAUS -> {
                logger.info { "Berliner Festspiele event '$title' is at ${location?.stringOrNullText("name") ?: "an unnamed room"}, not the Haus; skipping" }
                emptyList()
            }

            type == null -> {
                logger.info { "Berliner Festspiele event '$title' is a workshop, skipping" }
                emptyList()
            }

            else -> {
                val billing = billing(payload, page, event, title, type, location, document)
                val shopLinks = BerlinerFestspieleShopLinks(document)
                performances(event).mapNotNull { time -> performance(billing, time, shopLinks) }
            }
        }
    }

    /** What every performance of the event shares, read once per page. */
    @Suppress("LongParameterList") // The page's parts, each read once in scrape()
    private fun billing(
        payload: String,
        page: BerlinerFestspieleEventPage,
        event: JsonNode,
        title: String,
        type: TypedAs,
        location: JsonNode,
        document: Document
    ): Billing {
        val entry = event.flightStringOrNull("entryInformation")?.let { plainText(flightText(payload, it) ?: it) }
        val subtitle = event.flightStringOrNull("advertisingLine")?.let { flightText(payload, it) }?.let(::plainText)
        return Billing(
            url = page.url,
            festival = SECTION_FESTIVALS[page.section],
            title = title,
            type = type,
            subtitle = subtitle,
            description = event.flightStringOrNull("copytext")?.let { flightText(payload, it) }?.let(::plainText),
            room = location.stringOrNullText("name")?.substringAfter(", ", "")?.blankToNull(),
            imageUrl = document.selectFirst("meta[name=og:image], meta[property=og:image]")?.attr("content")?.blankToNull(),
            ticketUrl = event.flightStringOrNull("externTicketLink"),
            entry = entry,
            presale =
                entry
                    ?.let { PRICE.find(it) }
                    ?.groupValues
                    ?.get(1)
                    ?.replace(',', '.')
                    ?.let(::BigDecimal)
        )
    }

    private fun performance(
        billing: Billing,
        time: JsonNode,
        shopLinks: BerlinerFestspieleShopLinks
    ): ScrapedEvent? {
        val start = time.flightStringOrNull("startBfsDe").parseOffsetToBerlin()
        val id = time.flightStringOrNull("@id")
        if (start == null || id == null) {
            logger.warn { "Berliner Festspiele performance of '${billing.title}' on ${billing.url} has no start or id, skipping" }
            return null
        }
        val end = time.flightStringOrNull("endBfsDe").parseOffsetToBerlin()?.takeIf { it.isAfter(start) }
        val cancelled = time.path("isCancelled").asBoolean(false)
        val type = billing.type.type
        return ScrapedEvent(
            title = billing.title,
            subtitle = billing.subtitle,
            description = billing.description,
            eventType = type.name,
            typeIsFallback = billing.type.fallback,
            eventDate = start.toLocalDate(),
            startTime = start.toLocalTime().takeUnless { time.path("hideStartTime").asBoolean(false) },
            endDate = end?.toLocalDate(),
            endTime = end?.toLocalTime(),
            room = billing.room,
            imageUrl = billing.imageUrl,
            sourceUrl = billing.url,
            festivalHint = billing.festival,
            sourceId = "${EventSource.BERLINER_FESTSPIELE.sourceIdPrefix}$id",
            ticketUrl = billing.ticketUrl ?: shopLinks.forDate(time.flightStringOrNull("eventimTicketId"), start.toInstant()),
            pricePresale = billing.presale,
            priceNote = billing.entry,
            free = time.path("isFreeEntry").asBoolean(false) || detectFree(pricePresale = billing.presale, priceNote = billing.entry),
            status = if (cancelled) "CANCELLED" else "SCHEDULED",
            statusStated = cancelled,
            artists = if (type == EventType.CONCERT) buildArtistsForEventType(billing.title, billing.subtitle, type.name) else emptyList()
        )
    }

    /** The page's `bfs:event` with performances; the payload repeats a node, and a connected event has no `times` of its own. */
    private fun eventNode(payload: String): JsonNode? =
        EVENT_NODE
            .findAll(payload)
            .mapNotNull { match -> nodeAt(payload, match.range.first) }
            .firstOrNull { node -> performances(node).isNotEmpty() }

    private fun performances(event: JsonNode): List<JsonNode> =
        event
            .path("times")
            .properties()
            .map { it.value }
            .filter { it.has("startBfsDe") }
            .distinctBy { it.flightStringOrNull("@id") }

    /** The event's `bfs:location`: inline, or the node elsewhere in the payload that its id names. */
    private fun location(
        payload: String,
        event: JsonNode
    ): JsonNode? {
        val location = event.path("location")
        if (location.isObject) return location
        val id = location.asString("").blankToNull() ?: return null
        val at = Regex("""\{"@name":"[^"]*","@path":"[^"]*","@id":"${Regex.escape(id)}","@nodeType":"bfs:location"""").find(payload) ?: return null
        return nodeAt(payload, at.range.first)
    }

    private fun nodeAt(
        payload: String,
        start: Int
    ): JsonNode? = balancedJsonAt(payload, start)?.let { SCRAPER_JSON.readTreeOrNull(it, logger) { "Failed to parse a Berliner Festspiele node" } }

    /** The `form` label first, as it says what the evening is; then `eventType`; then the section's default, marked as one. Null for a workshop. */
    private fun eventType(
        event: JsonNode,
        section: String
    ): TypedAs? {
        val form = event.flightStringOrNull("form").orEmpty()
        val byForm =
            FORM_TYPES.firstOrNull { (pattern, _) -> pattern.containsMatchIn(form) }?.second
        if (byForm == SKIP) return null
        val byType = EVENT_TYPES[event.flightStringOrNull("eventType")]
        return (byForm ?: byType)?.let { TypedAs(it, fallback = false) } ?: TypedAs(SECTION_TYPES.getValue(section), fallback = true)
    }

    private fun JsonNode.stringOrNullText(field: String): String? = flightStringOrNull(field)?.let(::plainText)

    private fun plainText(html: String): String? = Jsoup.parseBodyFragment(html).text().blankToNull()

    private data class Billing(
        val url: String,
        val festival: String?,
        val title: String,
        val type: TypedAs,
        val subtitle: String?,
        val description: String?,
        val room: String?,
        val imageUrl: String?,
        val ticketUrl: String?,
        val entry: String?,
        val presale: BigDecimal?
    )

    private data class TypedAs(
        val type: EventType,
        val fallback: Boolean
    )

    private companion object {
        const val HAUS = "Haus der Berliner Festspiele"

        val EVENT_NODE = Regex("""\{"@name":"[^"]*","@path":"/bfs-mediathek/[^"]*","@id":"[^"]*","@nodeType":"bfs:event"""")

        /** The first amount of the entry text: `19, ermäßigt 12`, `17 – 58`. The text itself stays the note. */
        val PRICE = Regex("""^(\d{1,3}(?:,\d{2})?)\b""")

        /** A workshop is something to take part in (EVENT_SCOPE.md §3.2); it maps to this marker and is skipped. */
        val SKIP = EventType.OTHER

        val FORM_TYPES: List<Pair<Regex, EventType>> =
            listOf(
                Regex("""^(?!.*konzert).*workshop""", RegexOption.IGNORE_CASE) to SKIP,
                Regex("""konzert|concert""", RegexOption.IGNORE_CASE) to EventType.CONCERT,
                Regex("""gespräch|talk|lesung|buchpräsentation|diskurs|vortrag|lecture|podium""", RegexOption.IGNORE_CASE) to EventType.READING,
                Regex("""ausstellung|installation""", RegexOption.IGNORE_CASE) to EventType.EXHIBITION,
                Regex("""film|screening""", RegexOption.IGNORE_CASE) to EventType.SCREENING,
                Regex("""party""", RegexOption.IGNORE_CASE) to EventType.PARTY
            )

        val EVENT_TYPES: Map<String?, EventType> =
            mapOf(
                "MusicEvent" to EventType.CONCERT,
                "TheaterEvent" to EventType.SHOW,
                "DanceEvent" to EventType.SHOW,
                "PerformingArtsEvent" to EventType.SHOW,
                "ScreeningEvent" to EventType.SCREENING,
                "EducationEvent" to EventType.READING
            )

        val SECTION_TYPES: Map<String, EventType> =
            mapOf(
                "maerzmusik" to EventType.CONCERT,
                "jazzfest-berlin" to EventType.CONCERT,
                "theatertreffen" to EventType.SHOW,
                "treffen-junge-szene" to EventType.SHOW,
                "performing-arts-season" to EventType.SHOW,
                "reflexe-und-reflexionen" to EventType.READING
            )

        /** The festival's name per section, for `FestivalLinker`: a title names the work, not the festival. The season is no festival. */
        val SECTION_FESTIVALS: Map<String, String> =
            mapOf(
                "maerzmusik" to "MaerzMusik",
                "jazzfest-berlin" to "Jazzfest Berlin",
                "theatertreffen" to "Theatertreffen",
                "treffen-junge-szene" to "Treffen junge Szene",
                "reflexe-und-reflexionen" to "Reflexe & Reflexionen"
            )
    }
}
