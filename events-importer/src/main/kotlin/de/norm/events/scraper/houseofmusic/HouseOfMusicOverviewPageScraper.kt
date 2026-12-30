package de.norm.events.scraper.houseofmusic

import de.norm.events.event.ArtistRole
import de.norm.events.event.EventType
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.WixEventsWarmupData
import de.norm.events.scraper.billsMarket
import de.norm.events.scraper.billsTradeFairOrConference
import de.norm.events.scraper.buildArtistsForEventType
import de.norm.events.scraper.cleanEventTitle
import de.norm.events.scraper.inferConcertVenueType
import de.norm.events.scraper.isFestivalTitle
import de.norm.events.scraper.isNonArtistName
import de.norm.events.scraper.mapWixEventStatus
import de.norm.events.scraper.parseListing
import de.norm.events.scraper.parsePriceValue
import de.norm.events.scraper.parseWixSchedule
import de.norm.events.scraper.stringOrNull
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import tools.jackson.databind.JsonNode
import java.net.URI

/**
 * Pure parser for the House of Music home page, whose Wix Events widget lists the whole programme. Every field comes
 * from the `wix-warmup-data` JSON ([WixEventsWarmupData]); the venue hides each event's own page, so none is read.
 *
 * A quiz's text names its door price, `3 € per person, paid on the night`; no other event names a price.
 *
 * Every event registers externally. Its link is the ticket link unless it points to Instagram or back to this site,
 * which sell nothing. The type and the acts come from the title, since the payload carries no category or lineup.
 * The house writes `<act> | Album Pre Event`, `<act> - … Concert …`, `<label>: <act>; <act>`,
 * `<festival> | <act> + <act>` and `<series> w/ <act> + <act>`. A concert titled `<act> | <album>` (`Baby of the Bunch |
 * Ready for Love`) bills its head when the tail has no occasion word and no performer marker; a `<series> | <theme>`
 * concert would bill the series, so such a series goes into `SERIES`. Any other title goes to the shared title reader. A
 * known series also takes `feat.` (`K:noise RAW signal feat. In Your Pocket + White Forest`). Only a series in
 * `SERIES` does, since `<act> feat. <guest>` bills the act and its guest. The house also writes the marker with no
 * space (`Jam Session ft.Gene and the Council`), so the acts are read from a copy with the space; the title stays as
 * published. A title that only ends in "Concert" names
 * no act it can be cut from (`Ragde Lobo Medicine Music Concert`), so it bills none, and nor does a showcase
 * (`Listen To Berlin: Youth Showcase (Mw:m)`), which is a format. The three list shapes are a lineup, not a title
 * read as an act, so they are not title-derived: a festival title keeps them.
 *
 * The house also lets its room to a meetup (`Ableton User Group Berlin: Track Feedback Session`, `FLINTA* Connect
 * (Xmas Edition)`) and a film night (`Free DrinkWatchTalk short movie evening`). Its own words type these, and they bill no act. A title that names a
 * concert stays one, so a soundtrack concert is not read as a film night.
 *
 * A conference is dropped, EVENT_SCOPE.md §3.3: the shared trade-fair words, or the house's own `MetalCon`, a weekend of talks
 * and masterclasses for guitar musicians (event 15202). A meetup such as `FLINTA* Connect` stays. A market is dropped too,
 * EVENT_SCOPE.md §3.2 ([billsMarket]): `Gear Market / Instrumenten Flohmarkt` bills no act (event 22255).
 */
class HouseOfMusicOverviewPageScraper {
    private val logger = KotlinLogging.logger {}

    fun scrape(
        document: Document,
        baseUrl: String
    ): List<ScrapedEvent> {
        val events = WixEventsWarmupData.events(document, EventSource.HOUSE_OF_MUSIC) ?: return emptyList()
        return events.parseListing(logger, "House of Music event") { event(it, baseUrl) }.filterNot { event ->
            val reason =
                when {
                    isConference(event.title) -> "a conference"
                    billsMarket(event.title) -> "a market"
                    else -> null
                }
            (reason != null).also { if (it) logger.info { "Skipping House of Music event '${event.title}': $reason, out of scope" } }
        }
    }

    private fun isConference(title: String): Boolean = billsTradeFairOrConference(title, null) || METAL_CON.containsMatchIn(title)

    private fun event(
        node: JsonNode,
        baseUrl: String
    ): ScrapedEvent {
        val slug = requireNotNull(node.stringOrNull("slug")) { "House of Music event has no slug" }
        val cleanedTitle = cleanEventTitle(node.stringOrNull("title").orEmpty())
        val title = cleanedTitle.text
        require(title.isNotBlank()) { "House of Music event '$slug' has no title" }
        val schedule = parseWixSchedule(node.path("scheduling").path("config"))
        val date = requireNotNull(schedule.date) { "House of Music event '$slug' has no start date" }
        val type = if (OCCASION.containsMatchIn(title)) inferConcertVenueType(title) else inferConcertVenueType(title, null, VENUE_KEYWORDS)
        val description = node.stringOrNull("description")
        return ScrapedEvent(
            title = title,
            description = description,
            priceBoxOffice = DOOR_PRICE.find(description.orEmpty())?.let { parsePriceValue(it.value) },
            eventType = type,
            eventDate = date,
            startTime = schedule.startTime,
            endDate = schedule.endDate,
            endTime = schedule.endTime,
            sourceUrl = baseUrl,
            sourceId = "${EventSource.HOUSE_OF_MUSIC.sourceIdPrefix}$slug",
            ticketUrl =
                node
                    .path("registration")
                    .path("external")
                    .stringOrNull("registration")
                    ?.takeIf { sellsTickets(it, baseUrl) },
            soldOut = cleanedTitle.soldOut,
            status = mapWixEventStatus(node.path("status")),
            artists = actsOf(title.replace(UNSPACED_FEAT, "$1. "), type)
        )
    }

    private fun actsOf(
        title: String,
        type: String
    ): List<ScrapedArtist> {
        val (head, tail) = SEPARATOR.split(title, limit = 2).map { it.trim() } + listOf("")
        val lineup =
            when {
                LABEL_LIST.matches(title) -> title.substringAfter(':').split(';')
                tail.isNotEmpty() && isFestivalTitle(head) -> tail.split(" + ")
                else -> SERIES_LINEUP.matchEntire(title)?.let { it.groupValues[1].split(" + ") }
            }
        val names =
            when {
                type in ACTLESS_TYPES -> emptyList()
                lineup != null -> lineup
                tail.isNotEmpty() && OCCASION.containsMatchIn(tail) -> listOf(head)
                OCCASION.containsMatchIn(title) -> emptyList()
                billsPipeHead(title, head, tail, type) -> listOf(head)
                else -> return buildArtistsForEventType(title, subtitle = null, eventType = type)
            }
        return names
            .map { it.trim() }
            .filter { it.isNotEmpty() && !isNonArtistName(it) }
            .map { ScrapedArtist(name = it, role = ArtistRole.HEADLINER, titleDerived = lineup == null) }
    }

    /** `<act> | <album>` at a concert (event 15201); a tail with a performer marker names a series' guest instead. */
    private fun billsPipeHead(
        title: String,
        head: String,
        tail: String,
        type: String
    ): Boolean =
        type == EventType.CONCERT.name &&
            SEPARATOR.find(title)?.value?.trim() == "|" &&
            !isFestivalTitle(head) &&
            SERIES.none { it.equals(head, ignoreCase = true) } &&
            !PERFORMER_MARKER.containsMatchIn(tail)

    private fun sellsTickets(
        link: String,
        baseUrl: String
    ): Boolean {
        val host = runCatching { URI(link).host }.getOrNull()?.removePrefix("www.") ?: return false
        return host != "instagram.com" && host != URI(baseUrl).host.removePrefix("www.")
    }

    private companion object {
        /** The house's guitar conference, by its exact name; a broader `…Con` would catch a band. */
        val METAL_CON = Regex("""\bmetalcon\b""", RegexOption.IGNORE_CASE)

        /** `ft.Gene`: the shared guest markers need the space the house leaves out. An inline flag, since `IGNORE_CASE` widens `\p{Lu}`. */
        val UNSPACED_FEAT = Regex("""\b((?i:ft|feat))\.(?=\p{Lu})""")
        val SEPARATOR = Regex("""\s+[|\-–]\s+""")
        val LABEL_LIST = Regex("""^[^:;]+:\s*[^;]+(?:;[^;]+)+$""")
        val OCCASION = Regex("""\b(?:album|release|pre event|concert|konzert|showcase)\b""", RegexOption.IGNORE_CASE)
        val PERFORMER_MARKER = Regex("""(?:\b(?:feat|ft)\.|\bw/|\bwith\b)""", RegexOption.IGNORE_CASE)
        val SERIES = listOf("K:noise RAW signal")
        val SERIES_LINEUP =
            Regex(
                """^(?:[^\s/]+\s+w/|(?:${SERIES.joinToString("|") { Regex.escape(it) }})\s+(?:w/|feat\.?))\s+(.+)$""",
                RegexOption.IGNORE_CASE
            )
        val VENUE_KEYWORDS =
            mapOf(
                "user group" to EventType.OTHER.name,
                "feedback session" to EventType.OTHER.name,
                "connect" to EventType.OTHER.name,
                "movie" to EventType.SCREENING.name,
                "film" to EventType.SCREENING.name
            )

        /** The door price a quiz's text names: `3 € per person, paid on the night` (event 14514). */
        val DOOR_PRICE = Regex("""\d+(?:[.,]\d{1,2})?\s*(?:€|euro)\s+per\s+person,\s+paid\s+on\s+the\s+night""", RegexOption.IGNORE_CASE)

        val ACTLESS_TYPES = setOf(EventType.QUIZ.name, EventType.OTHER.name, EventType.SCREENING.name)
    }
}
