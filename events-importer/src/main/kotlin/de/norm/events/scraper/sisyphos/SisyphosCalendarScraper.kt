package de.norm.events.scraper.sisyphos

import de.norm.events.common.BERLIN
import de.norm.events.event.EventType
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.SCRAPER_JSON
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.cleanEventTitle
import de.norm.events.scraper.hasFreeEntryPhrase
import de.norm.events.scraper.mapSkippingFailures
import de.norm.events.scraper.readTreeOrNull
import de.norm.events.scraper.stringOrNull
import io.github.oshai.kotlinlogging.KotlinLogging
import tools.jackson.databind.JsonNode
import java.net.URI
import java.time.Instant
import java.time.LocalDate

/**
 * Pure parser for the club's own calendar feed (`dashboard.sisyphos-berlin.net/kalender-media/events.json`),
 * which fills the "Upcoming" and "Following Events" iframes on the homepage (ADR-038).
 *
 * Each entry is one night or weekend with a title, a subtitle, an HTML blurb, an image, and its
 * opening and closing as UTC instants (`startRaw`, `endRaw`). The `start` and `end` strings beside
 * them name no year and are not read. A ticketed night carries a `ticketLink` to its shop product.
 * The feed keeps past entries; the upsert drops them. The calendar has no entry id, so the
 * `sourceId` is keyed on the Berlin opening date, the key the shop and sisy.fan share.
 *
 * Every night is stored as a party, the market and the open day included (#2302). An entry whose title or
 * subtitle says the club is closed (`CLOSED THIS WEEKEND`, `Dieses Wochenende geschlossen`) is a notice, not a night, and is dropped.
 */
class SisyphosCalendarScraper {
    private val logger = KotlinLogging.logger {}

    /** Parses every entry in the calendar feed [json]. */
    fun scrape(json: String): List<ScrapedEvent> {
        val entries = parseEntries(json) ?: return emptyList()
        logger.info { "Found ${entries.size()} entry(ies) in the Sisyphos calendar" }

        val nights =
            entries.mapSkippingFailures(logger, { node -> "Sisyphos calendar entry '${node.stringOrNull("title")}'" }) { node ->
                parseEntry(node)
            }
        return nights
            .groupBy { it.sourceId }
            .map { (sourceId, sameDay) ->
                if (sameDay.size > 1) {
                    logger.warn {
                        "Sisyphos calendar has ${sameDay.size} entries opening on one day ($sourceId): ${sameDay.map { it.title }}; keeping the first"
                    }
                }
                sameDay.first()
            }
    }

    private fun parseEntries(json: String): JsonNode? {
        val root = SCRAPER_JSON.readTreeOrNull(json, logger) { "Failed to parse Sisyphos calendar feed" } ?: return null
        return root.takeIf { it.isArray } ?: run {
            logger.warn { "Sisyphos calendar feed is not an array" }
            null
        }
    }

    private fun parseEntry(node: JsonNode): ScrapedEvent? {
        val rawTitle = node.stringOrNull("title")
        if (rawTitle == null) {
            logger.warn { "Sisyphos calendar entry has no title, skipping" }
            return null
        }
        val start = node.stringOrNull("startRaw")?.let { Instant.parse(it).atZone(BERLIN) }
        if (start == null) {
            logger.warn { "Sisyphos calendar entry '$rawTitle' has no opening, skipping" }
            return null
        }
        val end = node.stringOrNull("endRaw")?.let { Instant.parse(it).atZone(BERLIN) }
        val subtitle = node.stringOrNull("subtitle")
        if (CLOSED.containsMatchIn("$rawTitle ${subtitle.orEmpty()}")) {
            logger.info { "Sisyphos calendar entry '$rawTitle' is a closure notice, skipping" }
            return null
        }
        val eventDate: LocalDate = start.toLocalDate()
        val cleanedTitle = cleanEventTitle(rawTitle)
        return ScrapedEvent(
            title = cleanedTitle.text,
            // "Party" is the calendar's default subtitle and says nothing the type does not.
            subtitle = subtitle?.takeUnless { it.equals(PARTY_SUBTITLE, ignoreCase = true) || hasFreeEntryPhrase(it) },
            description = sisyphosHtmlToText(node.stringOrNull("content")),
            eventType = EventType.PARTY.name,
            eventDate = eventDate,
            startTime = start.toLocalTime(),
            endDate = end?.toLocalDate(),
            endTime = end?.toLocalTime(),
            imageUrl = node.stringOrNull("image")?.takeIf(::isClubImage),
            sourceUrl = HOMEPAGE_URL,
            sourceId = "${EventSource.SISYPHOS.sourceIdPrefix}$eventDate",
            ticketUrl = node.stringOrNull("ticketLink")?.takeIf { it.startsWith("http") },
            free = hasFreeEntryPhrase(subtitle),
            soldOut = cleanedTitle.soldOut
        )
    }

    /** The club's own images; one past entry carried a stock placeholder from images.unsplash.com. */
    private fun isClubImage(url: String): Boolean =
        runCatching { URI(url).host }.getOrNull()?.let { it == CLUB_DOMAIN || it.endsWith(".$CLUB_DOMAIN") } ?: false

    companion object {
        const val FEED_URL = "https://dashboard.sisyphos-berlin.net/kalender-media/events.json"
        private const val HOMEPAGE_URL = "https://www.sisyphos-berlin.net/"

        private const val CLUB_DOMAIN = "sisyphos-berlin.net"
        private const val PARTY_SUBTITLE = "Party"
        private val CLOSED = Regex("""\b(?:geschlossen|closed)\b""", RegexOption.IGNORE_CASE)
    }
}
