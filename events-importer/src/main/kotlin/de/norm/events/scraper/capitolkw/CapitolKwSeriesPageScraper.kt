package de.norm.events.scraper.capitolkw

import de.norm.events.event.EventType
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.SCRAPER_JSON
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.childrensShowPhrase
import de.norm.events.scraper.forChildrenIf
import de.norm.events.scraper.parseEventStatus
import de.norm.events.scraper.parseIsoDate
import de.norm.events.scraper.parseListing
import de.norm.events.scraper.parseTime
import de.norm.events.scraper.resolveUrl
import de.norm.events.scraper.stringOrNull
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import tools.jackson.core.JacksonException
import tools.jackson.databind.JsonNode
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

/**
 * Pure parser for the CAPITOL's Kulturbühne series page, a cinema CMS page that renders its programme with JavaScript.
 *
 * The page embeds the whole series as `var filme = {…}` in an inline script, so the parser reads that JSON, not the DOM.
 * Each `film` is one production with its own `termine`, one per show, so a production with two dates gives two rows.
 * `nachtext` is the line the CMS prints under the title: `AUSVERKAUFT!` marks the show sold out.
 */
class CapitolKwSeriesPageScraper {
    private val logger = KotlinLogging.logger {}

    fun scrape(
        document: Document,
        baseUrl: String
    ): List<ScrapedEvent> {
        val series = seriesJson(document) ?: return emptyList()
        val shows =
            series.path("programm").path("filme").values().flatMap { film ->
                film
                    .path("vorstellungen")
                    .path("termine")
                    .values()
                    .map { film to it }
            }
        return shows.parseListing(logger, "CAPITOL Kulturbühne show", url = baseUrl) { (film, show) -> parseShow(film, show, baseUrl) }
    }

    private fun seriesJson(document: Document): JsonNode? {
        val script = document.select("script").firstOrNull { SERIES_VARIABLE in it.data() }
        if (script == null) {
            logger.warn { "CAPITOL series page has no '$SERIES_VARIABLE' script" }
            return null
        }
        // The object is followed by more statements, so the parser reads one value and stops.
        return try {
            SCRAPER_JSON.createParser(script.data().substringAfter(SERIES_VARIABLE)).use { it.readValueAsTree<JsonNode>() }
        } catch (e: JacksonException) {
            logger.warn(e) { "Failed to parse the CAPITOL series JSON" }
            null
        }
    }

    private fun parseShow(
        film: JsonNode,
        show: JsonNode,
        baseUrl: String
    ): ScrapedEvent? {
        val facts = film.path("filmfakten")
        val id = facts.stringOrNull("idf") ?: return null
        val title = facts.stringOrNull("titel") ?: return null
        val date = show.stringOrNull("datum")?.let(::parseIsoDate)
        if (date == null) {
            logger.warn { "CAPITOL show '$title' has no date, skipping" }
            return null
        }
        val subtitle = facts.stringOrNull("vortext")
        val note = facts.stringOrNull("nachtext").orEmpty()
        val type = eventTypeOf(title, subtitle)
        return ScrapedEvent(
            title = title,
            subtitle = subtitle,
            description = facts.stringOrNull("inhalt"),
            eventType = (type ?: FALLBACK_TYPE).name,
            typeIsFallback = type == null,
            eventDate = date,
            startTime = parseTime(show.stringOrNull("zeit")),
            room = show.stringOrNull("saal_bezeichnung"),
            imageUrl = facts.path("plakat_ids").stringOrNull("id")?.let { resolveUrl(baseUrl, "$POSTER_PATH$it") },
            sourceUrl = resolveUrl(baseUrl, "/detail/$id/${encodeUriComponent(title)}"),
            sourceId = "${EventSource.CAPITOL_KOENIGS_WUSTERHAUSEN.sourceIdPrefix}$id-$date",
            ticketUrl = show.stringOrNull("external_ticket_url"),
            soldOut = SOLD_OUT.containsMatchIn(note),
            status = parseEventStatus(note)
        ).forChildrenIf(childrensShowPhrase(title, subtitle))
    }

    companion object {
        private const val SERIES_VARIABLE = "var filme ="

        /** The poster size the series page itself shows; the larger ones sit under paths robots.txt disallows. */
        private const val POSTER_PATH = "/images/Breite_400px_RGB/"

        private val SOLD_OUT = Regex("""ausverkauft""", RegexOption.IGNORE_CASE)

        /** A Kulturbühne night that names no format of its own: the hall's stage programme is shows of one kind or another. */
        private val FALLBACK_TYPE = EventType.SHOW

        /** In order: `Liedkabarett` and `Musikkabarett` are cabaret, not concerts. */
        private val TYPES =
            listOf(
                EventType.READING to Regex("""\blesung""", RegexOption.IGNORE_CASE),
                EventType.COMEDY to Regex("""kabarett|comedy|satir""", RegexOption.IGNORE_CASE),
                EventType.CONCERT to Regex("""konzert|tribute|\bband\b""", RegexOption.IGNORE_CASE),
                EventType.SHOW to Regex("""theater|musical|\bshow\b""", RegexOption.IGNORE_CASE)
            )

        /** The type the title or else the line above it names, or null when neither names one. */
        internal fun eventTypeOf(
            title: String,
            subtitle: String?
        ): EventType? = typeIn(title) ?: subtitle?.let(::typeIn)

        private fun typeIn(text: String): EventType? = TYPES.firstOrNull { (_, words) -> words.containsMatchIn(text) }?.first

        /** The page's own detail link, which the CMS builds with JavaScript's `encodeURIComponent`. */
        internal fun encodeUriComponent(text: String): String =
            URLEncoder
                .encode(text, StandardCharsets.UTF_8)
                .replace("+", "%20")
                .replace("%21", "!")
                .replace("%27", "'")
                .replace("%28", "(")
                .replace("%29", ")")
                .replace("%7E", "~")
    }
}
