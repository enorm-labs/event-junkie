package de.norm.events.scraper.waschhaus

import de.norm.events.common.BERLIN
import de.norm.events.event.EventType
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.SCRAPER_JSON
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.buildArtistsForEventType
import de.norm.events.scraper.childrensShowPhrase
import de.norm.events.scraper.classifyByTitleKeyword
import de.norm.events.scraper.cleanEventTitle
import de.norm.events.scraper.forChildren
import de.norm.events.scraper.forChildrenIf
import de.norm.events.scraper.htmlParagraphText
import de.norm.events.scraper.isFestivalTitle
import de.norm.events.scraper.parseListing
import de.norm.events.scraper.readTreeOrNull
import de.norm.events.scraper.stringOrNull
import io.github.oshai.kotlinlogging.KotlinLogging
import tools.jackson.databind.JsonNode
import java.net.URI
import java.time.Duration
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/**
 * Pure parser for one response of the Waschhaus event list, the Odoo JSON-RPC route `/theme_prime_waschhaus/events`
 * that the `/veranstaltungen` page calls. Each event carries its Odoo `id`, the times in **UTC** (`date_begin`,
 * `admission_time`), the room (`location`), the house's own category (`event_type.name`), a sold-out flag and the shop.
 *
 * The category decides the type ([typeOf]), and a `Konzert` or `Party` row titled as a festival is one.
 * A `Workshop` or `Markt` row, and a `Turnier`, is a participation format
 * (EVENT_SCOPE.md §3.2) and is dropped. A `Familienprogramm` row and a `Schulvorstellung` are marked for children.
 * A row at T-Werk or the fabrik is dropped: both are other houses on the Schiffbauergasse, which the list also shows.
 * Odoo fills an end for every night and the page shows none, so only a run of a day or more keeps its end.
 */
class WaschhausApiScraper {
    private val logger = KotlinLogging.logger {}

    fun scrape(json: String): List<ScrapedEvent> {
        val root = SCRAPER_JSON.readTreeOrNull(json, logger) { "Waschhaus response is not JSON" } ?: return emptyList()
        return root
            .path("result")
            .path("events")
            .toList()
            .parseListing(logger, "a Waschhaus event") { parseEvent(it) }
    }

    private fun parseEvent(node: JsonNode): ScrapedEvent? {
        val id = node.path("id").asLong(0).takeIf { it > 0 } ?: return null.also { logger.warn { "Waschhaus event has no id, skipping" } }
        val title = node.stringOrNull("name")?.let { cleanEventTitle(it).text }
        val start = node.stringOrNull("date_begin")?.let(::berlinTime)
        val path = node.stringOrNull("url")
        if (title == null || start == null || path == null) {
            logger.warn { "Waschhaus event $id has no name, start or page, skipping" }
            return null
        }
        val location = node.stringOrNull("location")
        val category = node.path("event_type").stringOrNull("name")
        if (!inScope(location, category, title)) return null

        val subtitle = htmlParagraphText(node.stringOrNull("subtitle"))
        val type = typeOf(category, title, subtitle)
        val end = node.stringOrNull("date_end")?.let(::berlinTime)?.takeIf { Duration.between(start, it) >= Duration.ofDays(1) }
        val event =
            ScrapedEvent(
                title = title,
                subtitle = subtitle,
                eventType = type,
                typeIsFallback = category !in TYPED_CATEGORIES,
                eventDate = start.toLocalDate(),
                doorsTime = node.stringOrNull("admission_time")?.let(::berlinTime)?.toLocalTime(),
                startTime = start.toLocalTime(),
                endDate = end?.toLocalDate(),
                endTime = end?.toLocalTime(),
                room = location?.takeIf { it in ROOMS },
                imageUrl = node.stringOrNull("image_url")?.let { BASE.resolve(it).toString() },
                sourceUrl = BASE.resolve(path).toString(),
                sourceId = "${EventSource.WASCHHAUS.sourceIdPrefix}$id",
                ticketUrl = node.stringOrNull("ticket_url"),
                soldOut = node.path("sold_out").asBoolean(false),
                artists = buildArtistsForEventType(title.replace(OPEN_AIR_TAIL, ""), subtitle, type)
            )
        return when {
            category == FAMILY -> event.forChildren(FAMILY)
            else -> event.forChildrenIf(SCHOOL_SHOW.find(title)?.value ?: childrensShowPhrase(title, subtitle))
        }
    }

    /** Not a row at another house, and not a participation format. */
    private fun inScope(
        location: String?,
        category: String?,
        title: String
    ): Boolean =
        location?.let { OTHER_HOUSE.containsMatchIn(it) } != true &&
            category !in OUT_OF_SCOPE_CATEGORIES &&
            !PARTICIPATION_TITLE.containsMatchIn(title)

    /**
     * The house's category as a type. `Wort+` holds stand-up and cabaret, and also slams and live radio plays,
     * which their title words type a reading. `Interaktiv` holds quizzes, sing-alongs and improv, read by their words.
     */
    private fun typeOf(
        category: String?,
        title: String,
        subtitle: String?
    ): String =
        when (category) {
            "Konzert" -> if (isFestivalTitle(title)) EventType.FESTIVAL.name else EventType.CONCERT.name
            "Party" -> if (isFestivalTitle(title)) EventType.FESTIVAL.name else EventType.PARTY.name
            "Wort+" -> if (readsAloud(title, subtitle)) EventType.READING.name else EventType.COMEDY.name
            "Literatur & Diskurs" -> EventType.READING.name
            "Tanz" -> EventType.SHOW.name
            "Ausstellung" -> EventType.EXHIBITION.name
            "Film" -> EventType.SCREENING.name
            else -> wordType(title, subtitle) ?: if (category == FAMILY) EventType.SHOW.name else EventType.OTHER.name
        }

    private fun readsAloud(
        title: String,
        subtitle: String?
    ): Boolean = wordType(title, subtitle) == EventType.READING.name || subtitle?.let { SPOKEN.containsMatchIn(it) } == true

    private fun wordType(
        title: String,
        subtitle: String?
    ): String? = classifyByTitleKeyword(title) ?: subtitle?.let { classifyByTitleKeyword(it, isSubtitle = true) }

    private companion object {
        val BASE: URI = URI("https://www.waschhaus.de/")
        val ODOO_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")

        const val FAMILY = "Familienprogramm"

        /** The house's own rooms; a row in several of them names no single room. */
        val ROOMS = setOf("Arena", "Klub", "Saal", "Kesselhaus", "Open Air", "Kunstraum", "Studiohaus", "Seebühne")

        /** The categories that state the format; every other one leaves the type to the title's words. */
        val TYPED_CATEGORIES = setOf("Konzert", "Party", "Wort+", "Literatur & Diskurs", "Tanz", "Ausstellung", "Film")

        val OUT_OF_SCOPE_CATEGORIES = setOf("Workshop", "Markt")

        val OTHER_HOUSE = Regex("""\bT-Werk\b|\bfabrik\b""", RegexOption.IGNORE_CASE)

        /** A game tournament in the `Interaktiv` category (`Pong Turnier`). */
        val PARTICIPATION_TITLE = Regex("""turnier\b""", RegexOption.IGNORE_CASE)

        val SCHOOL_SHOW = Regex("""Schulvorstellung""", RegexOption.IGNORE_CASE)

        /** A `Live-Hörspiel`, a novel read on stage with sound (`Phantom der Oper`), and a talk billed by its `Thema:`. */
        val SPOKEN = Regex("""hörspiel|lesung|^thema:""", RegexOption.IGNORE_CASE)

        /** `WANDA - Open Air`: the room, not part of the act's name. */
        val OPEN_AIR_TAIL = Regex("""\s+[-–]\s+open air$""", RegexOption.IGNORE_CASE)

        /** Odoo's UTC wall time as Berlin time. */
        fun berlinTime(utc: String): LocalDateTime? =
            runCatching { LocalDateTime.parse(utc, ODOO_TIME) }
                .getOrNull()
                ?.let { ZonedDateTime.of(it, ZoneOffset.UTC).withZoneSameInstant(BERLIN).toLocalDateTime() }
    }
}

/** The `next_offset` of a list response that says `has_more`, or null at the end of the list. */
internal fun waschhausNextOffset(json: String): Int? {
    val result = runCatching { SCRAPER_JSON.readTree(json) }.getOrNull()?.path("result") ?: return null
    return result.path("next_offset").asInt(0).takeIf { result.path("has_more").asBoolean(false) && it > 0 }
}
