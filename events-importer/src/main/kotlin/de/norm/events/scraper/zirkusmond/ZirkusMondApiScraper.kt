package de.norm.events.scraper.zirkusmond

import de.norm.events.event.EventType
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.SCRAPER_JSON
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.descriptionTextOf
import de.norm.events.scraper.forChildren
import de.norm.events.scraper.parseListing
import de.norm.events.scraper.readTreeOrNull
import de.norm.events.scraper.stringOrNull
import io.github.oshai.kotlinlogging.KotlinLogging
import tools.jackson.databind.JsonNode
import java.math.BigDecimal
import java.net.URI
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter

/**
 * Zirkus Mond's API: `shows/` lists the ids of the shows to come, and `shows/<id>` one show with every date still to come.
 * A date carries its own id, the doors time (`admission_time`) and a sold-out flag; the show carries the price range.
 * The text is a styled HTML poster, often German and English in one, which the import cuts at its `DE`/`EN` labels
 * ([posterText]).
 */
class ZirkusMondApiScraper {
    private val logger = KotlinLogging.logger {}

    /** The ids of the shows the list names. */
    fun showIds(json: String): List<Long> {
        val root = SCRAPER_JSON.readTreeOrNull(json, logger) { "Failed to parse the Zirkus Mond show list" } ?: return emptyList()
        val shows = root.path("upcoming_shows")
        check(shows.isArray) { "Zirkus Mond show list has no 'upcoming_shows' array" }
        return shows.mapNotNull { show -> show.path("id").takeIf { it.isIntegralNumber }?.asLong() }
    }

    /** One event per date of the show in [json]. */
    fun scrape(json: String): List<ScrapedEvent> {
        val show = SCRAPER_JSON.readTreeOrNull(json, logger) { "Failed to parse a Zirkus Mond show" }?.path("show") ?: return emptyList()
        val dates = show.path("upcoming_events").toList()
        return dates.parseListing(logger, "Zirkus Mond date", url = "$SITE/shows/${show.path("id").asString("")}") { toEvent(show, it) }
    }

    private fun toEvent(
        show: JsonNode,
        date: JsonNode
    ): ScrapedEvent? {
        val ids = show.stringOrNull("id")?.let { showId -> date.stringOrNull("id")?.let { showId to it } }
        val title = show.stringOrNull("title")
        val start = date.stringOrNull("time_and_date")?.let(::parseStart)
        if (ids == null || title == null || start == null) {
            logger.warn { "Zirkus Mond date '${date.stringOrNull("time_and_date")}' of '$title' lacks an id, a title or a start, skipping it" }
            return null
        }
        val (showId, dateId) = ids
        val page = "$SITE/shows/$showId"
        val event =
            ScrapedEvent(
                title = title,
                description =
                    show
                        .stringOrNull("description")
                        ?.let(::tidy)
                        ?.let(::descriptionTextOf)
                        ?.let(::posterText),
                eventType = EventType.SHOW.name,
                eventDate = start.first,
                startTime = start.second,
                doorsTime = date.stringOrNull("admission_time")?.let(::parseZirkusMondClock),
                imageUrl = (show.stringOrNull("banner_image") ?: show.stringOrNull("card_image"))?.let { URI(SITE).resolve(it).toString() },
                ticketUrl = show.stringOrNull("third_party_reservation_link") ?: page,
                pricePresale = price(show, "min_ticket_price"),
                priceNote = priceRange(show),
                soldOut = date.path("sold_out").asBoolean(false) || show.path("sold_out").asBoolean(false),
                sourceUrl = page,
                sourceId = "${EventSource.ZIRKUS_MOND.sourceIdPrefix}$dateId"
            )
        return KIDS.find(title)?.let { event.forChildren(it.value) } ?: event
    }

    private fun parseStart(text: String): Pair<LocalDate, LocalTime>? {
        val match = START.matchEntire(text.trim()) ?: return null
        val (date, clock) = match.destructured
        return runCatching { LocalDate.parse(date, DATE) to LocalTime.parse(clock) }.getOrNull()
    }

    private fun parseZirkusMondClock(text: String): LocalTime? = runCatching { LocalTime.parse(text.trim().take(CLOCK_LENGTH)) }.getOrNull()

    private fun price(
        show: JsonNode,
        field: String
    ): BigDecimal? =
        show
            .path(field)
            .takeIf { it.isNumber && it.asDouble() > 0 }
            ?.decimalValue()
            ?.stripTrailingZeros()

    /** `25–35 €` when the show names a range, else null: the single price is [ScrapedEvent.pricePresale] alone. */
    private fun priceRange(show: JsonNode): String? {
        val low = price(show, "min_ticket_price") ?: return null
        val high = price(show, "max_ticket_price")?.takeIf { it > low } ?: return null
        return "${low.toPlainString()}–${high.toPlainString()} €"
    }

    /** The poster without the citation marks a text generator left in one (`[cite: 14]`) and the code fences around them. */
    private fun tidy(html: String): String? = html.replace(CITATION, "").replace(FENCE, "").blankToNull()

    /**
     * The poster's text without its ornament lines (`◆ ▲ ● ◆`), and with an inline language label (`EN • CLOWN SHOW`) on a
     * line of its own, so the import's bilingual cut finds it.
     */
    private fun posterText(text: String): String? =
        text
            .lines()
            .filter { line -> line.isBlank() || line.any { it.isLetterOrDigit() } }
            .joinToString("\n") { line -> INLINE_LABEL.replace(line, "$1\n$2") }
            .replace(EXTRA_BLANK_LINES, "\n\n")
            .blankToNull()

    private companion object {
        const val SITE = "https://zirkusmond.de"
        const val CLOCK_LENGTH = 5
        val START = Regex("""(\d{2}\.\d{2}\.\d{2}) at (\d{1,2}:\d{2})""")
        val DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM.yy")
        val KIDS = Regex("""Alles f(?:ü|u)r die Kids""", RegexOption.IGNORE_CASE)
        val CITATION = Regex("""\[cite:\s*\d+(?:,\s*\d+)*]""")
        val FENCE = Regex("""`{3,}""")
        val INLINE_LABEL = Regex("""^\s*(DE|EN)\s*•\s*(\S.*)$""")
        val EXTRA_BLANK_LINES = Regex("""\n{3,}""")
    }
}
