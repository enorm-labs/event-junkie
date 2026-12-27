package de.norm.events.scraper.tausend

import de.norm.events.event.ArtistRole
import de.norm.events.event.EventType
import de.norm.events.genretag.descriptionGenres
import de.norm.events.genretag.isGenreLabel
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.dateTitleId
import de.norm.events.scraper.isNonArtistName
import de.norm.events.scraper.jsonLdEvents
import de.norm.events.scraper.parseListing
import de.norm.events.scraper.schemaImageUrl
import de.norm.events.scraper.schemaName
import de.norm.events.scraper.schemaOffers
import de.norm.events.scraper.schemaStatus
import de.norm.events.scraper.splitSegmentOnConjunctions
import de.norm.events.scraper.stringOrNull
import de.norm.events.scraper.textAt
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import tools.jackson.databind.JsonNode
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeParseException

/**
 * Pure parser for Bar Tausend's Divi lineup page, `/lineup/`, which lists every announced night.
 *
 * The page carries a schema.org `MusicEvent` graph with full dates, image and Resident Advisor offer,
 * so the year-less `Do | 08.10. | 21 H` line is never read. The graph's `description` is cut at about
 * 300 characters, so the full text comes from each night's `.bt-lu-body` block, matched on the same
 * [sourceId], or on the date alone when the block names its acts and the graph names the night (event 21561). A `TICKETS`
 * button label at the top of the text is dropped. The graph's `endDate` is stored when it is after the start, except
 * a 3 am on the next morning: the page once gave that on every night as a placeholder. Silvester's 6 am is real
 * (event 21561). A series that names a style, `Tausend House` or `Tausend Electronica`, is the night's genre;
 * `Tausend Live` and a bare `Tausend` name none. A DJ night outside such a series is a house night when House is
 * the one style its text names (event 20173).
 *
 * A night named for its theme, `Chicago House New Year's Eve`, bills its acts in the graph's `performer` list (event 21561).
 *
 * A private booking is listed as the act `Closed Event` and is dropped (13348). The words `geschlossene Veranstaltung` alone
 * do not decide it: a public night that opens at 24 H after a booking says them too, as Le Salon Privé's does.
 */
class TausendOverviewPageScraper {
    private val logger = KotlinLogging.logger {}

    fun scrape(
        document: Document,
        baseUrl: String
    ): List<ScrapedEvent> {
        val nights = document.jsonLdEvents()
        val texts = descriptions(document)
        return nights.parseListing(logger, "Tausend night") { parseNight(it, texts, baseUrl) }
    }

    /** Each night's full text by `sourceId`, in whichever language the page is in. */
    fun descriptions(document: Document): Map<String, String?> {
        val graphIds =
            document
                .jsonLdEvents()
                .mapNotNull { node -> graphId(node) }
                .groupBy({ it.first }, { it.second })
        return document
            .select(".bt-lu-body")
            .mapNotNull { body ->
                val start = body.selectFirst(".bt-lu-date time[datetime]")?.attr("datetime")?.let(::nightStart)
                val name = body.textAt(".bt-lu-name")
                if (start == null || name.isNullOrBlank()) return@mapNotNull null
                val text =
                    body
                        .select(".bt-lu-text p")
                        .map { it.text().trim() }
                        .filter { it.isNotBlank() && !it.equals(TICKETS_LABEL, ignoreCase = true) }
                        .joinToString("\n")
                val byName = sourceId(start.date, name)
                val onDate = graphIds[start.date].orEmpty()
                val id = if (byName !in onDate && onDate.size == 1) onDate.single() else byName
                id to text.ifBlank { null }
            }.toMap()
    }

    /** The night's date and `sourceId` as [parseNight] keys it. */
    private fun graphId(node: JsonNode): Pair<LocalDate, String>? {
        val (act, _) = splitName(node.schemaName() ?: return null)
        val date = node.stringOrNull("startDate")?.let(::nightStart)?.date ?: return null
        return date to sourceId(date, act)
    }

    private fun parseNight(
        node: JsonNode,
        texts: Map<String, String?>,
        baseUrl: String
    ): ScrapedEvent? {
        val (act, series) = splitName(node.schemaName() ?: return null)
        val start = node.stringOrNull("startDate")?.let(::nightStart)
        if (start == null) {
            logger.warn { "Tausend night '$act' has no parseable startDate, skipping" }
            return null
        }
        if (act.equals(CLOSED_EVENT_ACT, ignoreCase = true)) {
            logger.info { "Tausend night '$act' on ${start.date} is a private booking, skipping" }
            return null
        }
        val end = node.stringOrNull("startDate")?.let { nightEnd(it, node.stringOrNull("endDate"), start.date) }
        val id = sourceId(start.date, act)
        val description = texts[id] ?: node.stringOrNull("description")
        val eventType = if (series?.contains(LIVE_SERIES, ignoreCase = true) == true) EventType.CONCERT.name else EventType.PARTY.name
        return ScrapedEvent(
            title = act,
            subtitle = series?.takeUnless { it.equals(act, ignoreCase = true) },
            description = description,
            eventType = eventType,
            genre =
                series
                    ?.let { SERIES_STYLE.matchEntire(it.trim()) }
                    ?.groupValues
                    ?.get(1)
                    ?.takeIf(::isGenreLabel)
                    ?: HOUSE.takeIf { eventType == EventType.PARTY.name && isHouseNight(description.orEmpty()) },
            eventDate = start.date,
            startTime = start.time,
            endDate = end?.toLocalDate(),
            endTime = end?.toLocalTime(),
            imageUrl = node.schemaImageUrl(),
            sourceUrl = node.stringOrNull("url")?.takeIf { it.startsWith("http") } ?: baseUrl,
            sourceId = id,
            ticketUrl = node.schemaOffers().firstNotNullOfOrNull { offer -> offer.stringOrNull("url")?.takeIf { it.startsWith("http") } },
            status = node.schemaStatus(),
            artists = performers(node, act, eventType) ?: artists(act, series, eventType, description)
        )
    }

    /** The graph's acts when none of them is the night's name, else null: most nights name the one act they bill. */
    private fun performers(
        node: JsonNode,
        act: String,
        eventType: String
    ): List<ScrapedArtist>? {
        val performer = node.path("performer")
        val names =
            (if (performer.isArray) performer.toList() else listOf(performer))
                .mapNotNull { it.stringOrNull("name")?.trim() }
                .filterNot { isNonArtistName(it) }
        if (names.isEmpty() || names.any { it.equals(act, ignoreCase = true) }) return null
        val role = if (eventType == EventType.CONCERT.name) ArtistRole.HEADLINER else ArtistRole.DJ
        return names.map { ScrapedArtist(name = it, role = role) }
    }

    /** A text with another style is left to the derivation, which a genre here would switch off. */
    private fun isHouseNight(text: String): Boolean = HOUSE_IN_TEXT.containsMatchIn(text) && descriptionGenres(text).isEmpty()

    /** `House Queens · Tausend Electronica` is the act, then the series; a series named twice has no act. */
    private fun splitName(name: String): Pair<String, String?> {
        val act = name.substringBefore(NAME_SEPARATOR).trim()
        val series = name.substringAfter(NAME_SEPARATOR, "").blankToNull()
        return act to series
    }

    /**
     * A live night bills its act as one headliner, because a band name carries `&`, unless the `&` adds a
     * DJ: `Desney Bailey & DJ Jauche` is a singer and a DJ set (11778). The night's credit line says the same in words:
     * `· Flashbaxx live & Daniel Paul DJ-Set ·` (13490). A DJ night splits a shared bill into its DJs.
     * A night whose act is its own series names nobody.
     */
    private fun artists(
        act: String,
        series: String?,
        eventType: String,
        description: String?
    ): List<ScrapedArtist> {
        if (act.equals(series, ignoreCase = true)) return emptyList()
        if (eventType == EventType.CONCERT.name) {
            val liveAndDj =
                LIVE_WITH_DJ.matchEntire(act)?.destructured?.toList()
                    ?: description
                        ?.let { LIVE_AND_DJ_SET_CREDIT.find(it) }
                        ?.destructured
                        ?.toList()
                        ?.takeIf { (live, dj) -> "$live & $dj".equals(act, ignoreCase = true) }
            if (liveAndDj != null) {
                val (live, dj) = liveAndDj
                return listOf(ScrapedArtist(name = live, role = ArtistRole.HEADLINER), ScrapedArtist(name = dj, role = ArtistRole.DJ))
            }
        }
        val names = if (eventType == EventType.CONCERT.name) listOf(act) else splitSegmentOnConjunctions(act)
        val role = if (eventType == EventType.CONCERT.name) ArtistRole.HEADLINER else ArtistRole.DJ
        return names.filterNot { isNonArtistName(it) }.map { ScrapedArtist(name = it, role = role) }
    }

    private fun sourceId(
        date: LocalDate,
        act: String
    ): String = EventSource.TAUSEND.dateTitleId(date, act)

    /**
     * The dated night and its start. The venue prints a midnight start as `24 H` on the night before,
     * and the timestamp names the next morning, so it becomes 23:59 on the printed night, as Junction Bar's does (#2313).
     */
    private fun nightStart(timestamp: String): NightStart? {
        val local = localDateTime(timestamp) ?: return null
        return if (local.toLocalTime() == LocalTime.MIDNIGHT) {
            NightStart(local.toLocalDate().minusDays(1), END_OF_NIGHT)
        } else {
            NightStart(local.toLocalDate(), local.toLocalTime())
        }
    }

    /** The night's end, unless it is missing, not after [startTimestamp], or the 3 am placeholder on the morning after [night]. */
    private fun nightEnd(
        startTimestamp: String,
        endTimestamp: String?,
        night: LocalDate
    ): LocalDateTime? {
        val start = localDateTime(startTimestamp) ?: return null
        val end = endTimestamp?.let(::localDateTime) ?: return null
        val placeholder = end.toLocalTime() == PLACEHOLDER_END && end.toLocalDate() == night.plusDays(1)
        return end.takeIf { it.isAfter(start) && !placeholder }
    }

    private data class NightStart(
        val date: LocalDate,
        val time: LocalTime
    )

    companion object {
        private const val NAME_SEPARATOR = "·"
        private const val LIVE_SERIES = "Live"

        /** The style a house series names after the house: `Tausend House`. */
        private val SERIES_STYLE = Regex("""Tausend\s+(.+)""", RegexOption.IGNORE_CASE)
        private const val HOUSE = "House"

        /** The text is German, where a capital `House` is the style: `Facetten von House`. `House of …` is a name. */
        private val HOUSE_IN_TEXT = Regex("""\bHouse\b(?!\s+of\b)""")
        private const val CLOSED_EVENT_ACT = "Closed Event"
        private const val TICKETS_LABEL = "TICKETS"
        private val LIVE_WITH_DJ = Regex("""(.+?)\s+&\s+(DJ\s+.+)""")
        private val LIVE_AND_DJ_SET_CREDIT = Regex("""·\s*([^·\n]+?)\s+live\s+&\s+([^·\n]+?)\s+DJ-Set\s*·""", RegexOption.IGNORE_CASE)
        private val END_OF_NIGHT: LocalTime = LocalTime.of(23, 59)
        private val PLACEHOLDER_END: LocalTime = LocalTime.of(3, 0)
    }
}

private const val LOCAL_DATE_TIME_LENGTH = 19

private fun localDateTime(timestamp: String): LocalDateTime? =
    try {
        LocalDateTime.parse(timestamp.take(LOCAL_DATE_TIME_LENGTH))
    } catch (_: DateTimeParseException) {
        null
    }
