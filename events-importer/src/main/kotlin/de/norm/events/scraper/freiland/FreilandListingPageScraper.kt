package de.norm.events.scraper.freiland

import de.norm.events.event.EventType
import de.norm.events.scraper.DOORS_LABELS
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.cleanEventTitle
import de.norm.events.scraper.endOn
import de.norm.events.scraper.hasFreeEntryPhrase
import de.norm.events.scraper.labelledClock
import de.norm.events.scraper.orderDoorsBeforeStart
import de.norm.events.scraper.parseListing
import de.norm.events.scraper.parseTime
import de.norm.events.scraper.resolveUrl
import de.norm.events.scraper.stringOrNull
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import tools.jackson.databind.JsonNode
import java.time.Clock
import java.time.LocalDate
import java.time.LocalTime

/**
 * Pure parser for `/de/events`, a Laravel and Inertia page. Its `#app` element's `data-page` JSON holds every
 * upcoming date under `props.nextDates`: title, date, clocks, house, categories and text. The text belongs to the
 * series, so each date of one carries the same blocks, a lineup for one night included.
 *
 * The categories decide the scope ([inScope]) and the type ([typeOf]). An uncategorised row is kept.
 */
class FreilandListingPageScraper(
    private val clock: Clock
) {
    private val logger = KotlinLogging.logger {}

    fun scrape(
        document: Document,
        baseUrl: String
    ): List<ScrapedEvent> {
        val dates = inertiaProps(document, logger)?.path("nextDates")?.takeIf { it.isArray } ?: return emptyList()
        val latest = LocalDate.now(clock).plusYears(MAX_YEARS_AHEAD)
        return dates.toList().parseListing(logger, "freiLand date", url = baseUrl) { toScrapedEvent(it, baseUrl, latest) }
    }

    private fun toScrapedEvent(
        row: JsonNode,
        baseUrl: String,
        latest: LocalDate
    ): ScrapedEvent? {
        val dateId = row.stringOrNull("id")
        val cleaned = cleanEventTitle(row.stringOrNull("title").orEmpty())
        val title = cleaned.text.blankToNull()
        val date = dateOf(row)
        if (dateId == null || title == null || date == null) {
            logger.warn { "Skipping freiLand date ${dateId ?: "without an id"}: no title or date" }
            return null
        }
        val categories = categoriesOf(row)
        if (!inScope(categories)) {
            logger.info { "Dropping freiLand date '$title' ($dateId): categories $categories" }
            return null
        }
        if (date.isAfter(latest)) {
            logger.warn { "Skipping freiLand date '$title' ($dateId): its year ${date.year} is a typo" }
            return null
        }
        val text = FreilandText.of(row.path("description"), baseUrl)
        val start = parseTime(row.stringOrNull("timeStart"))
        val end = parseTime(row.stringOrNull("timeEnd"))?.takeUnless { it == OPEN_END }
        val (doors, startTime) = orderDoorsBeforeStart(labelledClock(text.description, DOORS_LABELS), start)
        return ScrapedEvent(
            title = title,
            description = text.description,
            eventType = typeOf(categories, start),
            eventDate = date,
            doorsTime = doors,
            startTime = startTime,
            endDate = end?.let { endOn(date, start, it) },
            endTime = end,
            room = row.path("locations").firstOrNull()?.stringOrNull("title"),
            sourceUrl = resolveUrl(baseUrl, eventPath(row, date) ?: return null),
            sourceId = "${EventSource.FREILAND.sourceIdPrefix}$dateId",
            ticketUrl = text.ticketUrl,
            free = hasFreeEntryPhrase(text.description),
            soldOut = cleaned.soldOut
        )
    }

    private fun dateOf(row: JsonNode): LocalDate? {
        val year = row.stringOrNull("year")?.toIntOrNull() ?: return null
        val month = row.stringOrNull("month")?.toIntOrNull() ?: return null
        val day = row.stringOrNull("day")?.toIntOrNull() ?: return null
        return runCatching { LocalDate.of(year, month, day) }.getOrNull()
    }

    /** The site's own route for one date: `/de/event/{eventId}/{slug}/{yyyy-mm-dd}`. */
    private fun eventPath(
        row: JsonNode,
        date: LocalDate
    ): String? {
        val eventId = row.stringOrNull("eventId") ?: return null
        val slug = row.stringOrNull("slug") ?: return null
        return "/de/event/$eventId/$slug/$date"
    }

    private fun categoriesOf(row: JsonNode): Set<String> =
        row
            .path("categories")
            .mapNotNull { it.asString("").blankToNull()?.lowercase() }
            .toSet()

    private companion object {
        /** A date further ahead is a typo for a past one: the listing carries a `2525` row. */
        const val MAX_YEARS_AHEAD = 2L

        /** What the CMS stores for a night with no stated end. */
        val OPEN_END: LocalTime = LocalTime.of(23, 59)
    }
}

/**
 * Whether a date with these [categories] is on the programme. Counselling, courses, workshops and youth work are out,
 * and so is a row with no stage category: the bar nights (`Tresen`), the soli dinner, the gaming afternoon.
 */
internal fun inScope(categories: Set<String>): Boolean = categories.isEmpty() || (categories.none { it in PARTICIPATION } && categories.any { it in STAGE })

/**
 * The type the [categories] give, the strongest first. Music with dancing is a DJ night, as the open decks are. A
 * `Tanz` row alone is a dance evening to a live musician, as a ceilidh is (EVENT_SCOPE.md §3.1). An uncategorised
 * row that starts at [LATE_START] is a club night, else it takes the default.
 */
internal fun typeOf(
    categories: Set<String>,
    start: LocalTime?
): String? =
    TYPE_BY_CATEGORY.entries
        .firstOrNull { it.key in categories }
        ?.value
        ?.name
        ?: when {
            MUSIC in categories && DANCE in categories -> EventType.PARTY.name
            MUSIC in categories || DANCE in categories -> EventType.CONCERT.name
            categories.isEmpty() && start != null && start >= LATE_START -> EventType.PARTY.name
            else -> null
        }

private const val MUSIC = "musik"
private const val DANCE = "tanz"

private val LATE_START: LocalTime = LocalTime.of(22, 0)

private val TYPE_BY_CATEGORY: Map<String, EventType> =
    linkedMapOf(
        "party" to EventType.PARTY,
        "konzert" to EventType.CONCERT,
        "festival" to EventType.FESTIVAL,
        "theater" to EventType.SHOW,
        "lesung" to EventType.READING,
        "vortrag" to EventType.READING,
        "film" to EventType.SCREENING,
        "ausstellung" to EventType.EXHIBITION
    )

private val STAGE: Set<String> = TYPE_BY_CATEGORY.keys + setOf(MUSIC, DANCE, "kunst")

private val PARTICIPATION: Set<String> = setOf("beratung", "bildung", "workshop", "werkstatt", "jugendarbeit")
