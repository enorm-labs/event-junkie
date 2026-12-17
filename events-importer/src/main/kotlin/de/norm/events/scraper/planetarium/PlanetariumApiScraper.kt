package de.norm.events.scraper.planetarium

import de.norm.events.event.EventType
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.SCRAPER_JSON
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.cleanEventTitle
import de.norm.events.scraper.decodeHtmlEntities
import de.norm.events.scraper.forChildrenIf
import de.norm.events.scraper.mapSkippingFailures
import de.norm.events.scraper.stringOrNull
import io.github.oshai.kotlinlogging.KotlinLogging
import tools.jackson.databind.JsonNode
import java.net.URI
import java.time.LocalDateTime

/** A house of the Stiftung Planetarium Berlin, and how the feed places a date there. */
enum class PlanetariumSite(
    val eventSource: EventSource,
    val locationId: String
) {
    ZEISS_GROSSPLANETARIUM(EventSource.ZEISS_GROSSPLANETARIUM, "1"),
    ARCHENHOLD_STERNWARTE(EventSource.ARCHENHOLD_STERNWARTE, "3"),
    WILHELM_FOERSTER_STERNWARTE(EventSource.WILHELM_FOERSTER_STERNWARTE, MUNSTERDAMM),
    PLANETARIUM_AM_INSULANER(EventSource.PLANETARIUM_AM_INSULANER, MUNSTERDAMM),
    HELLEUM_II(EventSource.HELLEUM_II, "6");

    /** Whether a date at [locationId] in [rooms] is this house's. The two houses on the Insulaner hill share one location. */
    fun holds(
        locationId: String,
        rooms: String
    ): Boolean =
        when {
            locationId != this.locationId -> false
            locationId != MUNSTERDAMM -> true
            else -> (DOME_ROOM in rooms) == (this == PLANETARIUM_AM_INSULANER)
        }
}

/** A row of the feed and whether its categories file it as music, which the event page may type a concert. */
data class PlanetariumListing(
    val event: ScrapedEvent,
    val music: Boolean
)

/**
 * Pure parser for the two Drupal views the `/tickets` app reads: `rest_event_dates`, one row per performance at every
 * house, and `rest_event_pages`, one row per production and language with its categories. A date joins the German page
 * that lists its `field_event` at the same `field_location_id`, as the app joins them; a date without one is not shown there.
 *
 * - **The categories set the scope** ([inScope], EVENT_SCOPE.md §3.2 and §3.5). They overlap: a regular dome show is filed
 *   under `Planetarium` and `Wissenschaftstheater`, and a dome show at the Archenhold-Sternwarte also under `Sternwarte`.
 * - The ticket shop holds the prices. A date sold online links its shop page, built as the app builds it.
 */
class PlanetariumApiScraper {
    private val logger = KotlinLogging.logger {}

    fun scrape(
        datesJson: String,
        pagesJson: String,
        baseUrl: String,
        site: PlanetariumSite
    ): List<PlanetariumListing> {
        val pages = germanPagesByEvent(SCRAPER_JSON.readTree(pagesJson))
        val dates = SCRAPER_JSON.readTree(datesJson).toList()
        val repeated =
            dates
                .groupingBy { it.stringOrNull("field_deeplink_id") }
                .eachCount()
                .filterValues { it > 1 }
                .keys
        val listings =
            dates.mapSkippingFailures(logger, "Planetarium date") { date ->
                val page = pages[(date.stringOrNull("field_event") to date.stringOrNull("field_location_id"))] ?: return@mapSkippingFailures null
                toListing(date, page, baseUrl, site, repeated)
            }
        logger.info { "Found ${dates.size} Planetarium date(s), ${listings.size} at ${site.name} and in scope from $baseUrl" }
        return listings
    }

    private fun germanPagesByEvent(pages: JsonNode): Map<Pair<String, String?>, JsonNode> =
        buildMap {
            pages.filter { it.stringOrNull("langcode") == GERMAN }.forEach { page ->
                page.stringOrNull("field_event").orEmpty().split(",").map(String::trim).filter(String::isNotEmpty).forEach { event ->
                    putIfAbsent(event to page.stringOrNull("field_location_id"), page)
                }
            }
        }

    private fun toListing(
        date: JsonNode,
        page: JsonNode,
        baseUrl: String,
        site: PlanetariumSite,
        repeated: Set<String?>
    ): PlanetariumListing? {
        val rooms = page.stringOrNull("field_rooms").orEmpty()
        if (!site.holds(date.stringOrNull("field_location_id").orEmpty(), rooms)) return null
        val categories = categoriesOf(page)
        val age = page.stringOrNull("field_age_limit")?.toIntOrNull()
        if (!inScope(categories, age)) return null
        val title = page.stringOrNull("title")?.let { cleanEventTitle(decodeHtmlEntities(it)).text } ?: return null
        val start = date.stringOrNull("field_event_time")?.let(LocalDateTime::parse) ?: return null
        val end =
            date
                .stringOrNull("field_length_minutes")
                ?.toLongOrNull()
                ?.takeIf { it > 0 }
                ?.let(start::plusMinutes)
        val deeplink = date.stringOrNull("field_deeplink_id") ?: return null
        val key = if (deeplink in repeated) "$deeplink-$start" else deeplink
        val event =
            ScrapedEvent(
                title = title,
                subtitle = page.stringOrNull("field_subtitle")?.let(::decodeHtmlEntities)?.takeUnless { it == CINEMA || it.equals(title, ignoreCase = true) },
                eventType = if (categories.any { it in READING }) EventType.READING.name else EventType.SHOW.name,
                eventDate = start.toLocalDate(),
                startTime = start.toLocalTime(),
                endDate = end?.toLocalDate(),
                endTime = end?.toLocalTime(),
                room = rooms.takeUnless { it.isEmpty() || ',' in it },
                sourceUrl = URI(baseUrl).resolve(page.stringOrNull("view_node") ?: return null).toString(),
                sourceId = "${site.eventSource.sourceIdPrefix}$key",
                ticketUrl = ticketUrl(date, deeplink),
                free = date.stringOrNull("field_free_entrance") == FLAG_SET || page.stringOrNull("field_free_admission") == FLAG_SET,
                soldOut = date.stringOrNull("field_free_seats") == "0"
            ).forChildrenIf(CHILDREN_AND_FAMILY.takeIf { isChildrensShow(categories, age) })
        return PlanetariumListing(event, music = isMusic(categories))
    }

    private fun categoriesOf(page: JsonNode): Set<String> =
        decodeHtmlEntities(page.stringOrNull("term_node_tid").orEmpty())
            .split(",")
            .map(String::trim)
            .filter(String::isNotEmpty)
            .toSet()

    /** The external shop's URL, or the Stiftung's own shop page for the date; none for a date booked by phone. */
    private fun ticketUrl(
        date: JsonNode,
        deeplink: String
    ): String? =
        date.stringOrNull("field_external_ticket_url")?.takeIf { it.startsWith("http") }
            ?: "$TICKET_SHOP$deeplink".takeUnless { date.stringOrNull("field_no_online_tickets") == FLAG_SET }

    companion object {
        /**
         * Films, workshops and courses are out whatever else a row is filed under. An observatory row is out unless it is
         * also a dome show: the observing nights and tours go, a children's dome show at the Archenhold-Sternwarte stays. Then
         * a music, reading or talk category keeps a row, and so does a show for children under ten. A science-theatre row
         * stays only off the dome, where it is no regular dome show. Every other row is a dome show or a group booking.
         */
        fun inScope(
            categories: Set<String>,
            age: Int?
        ): Boolean =
            when {
                categories.any { it in FILM_OR_PARTICIPATION } -> false
                OBSERVATORY in categories && DOME !in categories -> false
                categories.any { it in MUSIC || it in READING } -> true
                isChildrensShow(categories, age) -> true
                else -> SCIENCE_THEATRE in categories && DOME !in categories
            }

        /** `Kinder & Familie`, for an age under ten (EVENT_SCOPE.md §3.5); a row with no age counts as one. */
        fun isChildrensShow(
            categories: Set<String>,
            age: Int?
        ): Boolean = CHILDREN_AND_FAMILY in categories && (age == null || age < TEN_AND_UP)

        /** A music category, unless a children's, reading or talk category says what the evening is instead. */
        fun isMusic(categories: Set<String>): Boolean =
            MUSIC_CATEGORY in categories ||
                (HIGHLIGHTS in categories && categories.none { it == CHILDREN_AND_FAMILY || it in READING })
    }
}

private const val GERMAN = "De"
private const val FLAG_SET = "1"
private const val CINEMA = "Kino"
private const val DOME_ROOM = "Planetariumssaal"
private const val MUNSTERDAMM = "4"
private const val TICKET_SHOP = "https://tickets.planetarium.berlin/Event/Detail?Event="
private const val TEN_AND_UP = 10

private const val DOME = "Planetarium"
private const val OBSERVATORY = "Sternwarte"
private const val SCIENCE_THEATRE = "Wissenschaftstheater"
private const val CHILDREN_AND_FAMILY = "Kinder & Familie"
private const val MUSIC_CATEGORY = "Musik"
private const val HIGHLIGHTS = "Highlights & Konzerte"
private val MUSIC = setOf(HIGHLIGHTS, MUSIC_CATEGORY)
private val READING = setOf("Hörspiele & Lesungen", "Vorträge")
private val FILM_OR_PARTICIPATION = setOf("Kino", "Workshops & Kurse")
