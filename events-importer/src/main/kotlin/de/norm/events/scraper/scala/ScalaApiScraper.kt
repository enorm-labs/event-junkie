package de.norm.events.scraper.scala

import de.norm.events.common.deshout
import de.norm.events.event.ArtistRole
import de.norm.events.event.EventStatus
import de.norm.events.event.EventType
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.SCRAPER_JSON
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.cleanEventTitle
import de.norm.events.scraper.inferVenueFormatType
import de.norm.events.scraper.isNonArtistName
import de.norm.events.scraper.parseListing
import de.norm.events.scraper.parseOffsetToBerlin
import de.norm.events.scraper.readTreeOrNull
import de.norm.events.scraper.stringOrNull
import io.github.oshai.kotlinlogging.KotlinLogging
import tools.jackson.databind.JsonNode

/**
 * Pure parser for the Scala Kulturpalast's two Cineamo collections: the future showings and the cinema's contents,
 * which carry each show's text and poster.
 *
 * - **A film has a `movieId`; a stage show has none.** Films are out of scope and dropped before the listing.
 * - **The house titles every show in capitals** and stores none in another spelling, so the title stays as printed.
 * - **The type is the title's format word** ([FORMATS]), as no field states it. A title with none stays `OTHER`.
 * - **The act heads the title**, before its programme's dash or quote: `JULIA ALSHEIMER "JA, SCHATZ" - COMEDY`. A blues
 * night names its bands after the colon. A poetry slam bills no one.
 */
class ScalaApiScraper {
    private val logger = KotlinLogging.logger {}

    fun scrape(
        showingsJson: String,
        contentsJson: String
    ): List<ScrapedEvent> {
        val showings = embedded(showingsJson, "showings") ?: return emptyList()
        val contents = embedded(contentsJson, "contents").orEmpty().associateBy { it.path("id").asString("") }
        val (films, shows) = showings.partition { !it.path("movieId").isNull && !it.path("movieId").isMissingNode }
        logger.debug { "Skipping ${films.size} Scala film showing(s)" }
        return shows.parseListing(logger, "Scala showing", url = PROGRAMME_URL) { toScrapedEvent(it, contents) }
    }

    private fun embedded(
        json: String,
        collection: String
    ): List<JsonNode>? {
        val root = SCRAPER_JSON.readTreeOrNull(json, logger) { "Failed to parse Scala $collection response" } ?: return null
        val rows = root.path("_embedded").path(collection)
        if (!rows.isArray) {
            logger.warn { "Scala $collection response has no '_embedded.$collection' array" }
            return null
        }
        return rows.toList()
    }

    private fun toScrapedEvent(
        showing: JsonNode,
        contents: Map<String, JsonNode>
    ): ScrapedEvent? {
        val id = showing.stringOrNull("id")
        val contentId = showing.stringOrNull("contentId")
        val title = showing.stringOrNull("name")?.let { cleanEventTitle(it).text }
        val start = showing.stringOrNull("startDatetime").parseOffsetToBerlin()
        if (id == null || title.isNullOrBlank() || start == null) {
            logger.warn { "Scala showing '${showing.stringOrNull("name")}' has no id, title or start, skipping" }
            return null
        }
        val content = contentId?.let { contents[it] }
        val type = inferVenueFormatType(title, null, FORMATS)
        return ScrapedEvent(
            title = title,
            description = content?.stringOrNull("description")?.let(::tidyText),
            eventType = type,
            eventDate = start.toLocalDate(),
            startTime = start.toLocalTime(),
            imageUrl = content?.stringOrNull("posterImageUrl"),
            sourceUrl = contentId?.let { "$PROGRAMME_URL/$it" } ?: PROGRAMME_URL,
            sourceId = "${EventSource.SCALA.sourceIdPrefix}$id",
            ticketUrl = showing.path("ticketUrls").stringOrNull("default") ?: showing.stringOrNull("onlineTicketUrl"),
            status = if (CANCELLED.containsMatchIn(showing.stringOrNull("state").orEmpty())) EventStatus.CANCELLED.name else EventStatus.SCHEDULED.name,
            artists = actsOf(title)
        )
    }

    internal companion object {
        const val PROGRAMME_URL = "https://www.scala-werder.de/de/programm"

        /** The house's format words and the type each files, checked in this order before the shared title cues. */
        val FORMATS =
            linkedMapOf(
                "konzert" to EventType.CONCERT.name,
                "blues night" to EventType.CONCERT.name,
                "comedy" to EventType.COMEDY.name,
                "kabarett" to EventType.COMEDY.name,
                "pfeffermühle" to EventType.COMEDY.name,
                "lesung" to EventType.READING.name,
                "vortrag" to EventType.READING.name
            )

        private val CANCELLED = Regex("""cancel""", RegexOption.IGNORE_CASE)

        /** The blues night's bands after its colon: `SCALA BLUES NIGHT: PASSOVER BLUES UND JOSA`. */
        private val BLUES_NIGHT = Regex("""^SCALA BLUES NIGHT:\s*(.+)$""", RegexOption.IGNORE_CASE)

        /** Where the act's name ends: the programme's dash, or its quoted name. */
        private val ACT_END = Regex("""\s+[-–]\s+|\s*["„“”]""")

        private val ACT_JOIN = Regex("""\s+&\s+""")
        private val BAND_JOIN = Regex("""\s+(?:&|und)\s+""", RegexOption.IGNORE_CASE)
        private val SLAM = Regex("""\bslam\b""", RegexOption.IGNORE_CASE)

        /**
         * The acts a title names, de-shouted with a small `und` and each side of a bare `&` (`Dietmar&Klaus`).
         * None for a slam, or a title with no act before a dash or a quote.
         */
        fun actsOf(title: String): List<ScrapedArtist> {
            if (SLAM.containsMatchIn(title)) return emptyList()
            val names =
                BLUES_NIGHT
                    .find(title)
                    ?.groupValues
                    ?.get(1)
                    ?.split(BAND_JOIN)
                    ?: ACT_END.find(title)?.let { title.substring(0, it.range.first).split(ACT_JOIN) }
                    ?: return emptyList()
            return names
                .map { name ->
                    name
                        .trim()
                        .split('&')
                        .joinToString("&") { deshout(it) }
                        .replace(" Und ", " und ")
                }.filter { it.isNotEmpty() && !isNonArtistName(it) }
                .map { ScrapedArtist(name = it, role = ArtistRole.HEADLINER) }
        }

        /** The text with each line trimmed and at most one blank line between paragraphs. */
        fun tidyText(text: String): String? =
            text
                .lines()
                .joinToString("\n") { it.trim() }
                .replace(Regex("""\n{3,}"""), "\n\n")
                .trim()
                .ifEmpty { null }
    }
}
