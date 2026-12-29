package de.norm.events.scraper

import de.norm.events.common.BERLIN
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.Jsoup
import tools.jackson.core.JacksonException
import tools.jackson.databind.JsonNode
import java.net.URI
import java.net.URISyntaxException
import java.time.Clock
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.Period
import java.time.format.DateTimeParseException

// The reader for a WordPress venue on The Events Calendar, whose REST API
// (`/wp-json/tribe/events/v1/events`) returns the events that start from today, or from the
// `start_date` the request names. The venue maps each event; the page shape, the cursor walk and
// the field readers live here.

private val logger = KotlinLogging.logger {}

/**
 * The plugin's own blocks inside a block-editor description: schedule, price, venue, export links. Also the Avada
 * theme's stand-in for a video until the visitor consents: `Aus datenschutzrechtlichen Gründen benötigt YouTube …` (#7649).
 */
private const val TEC_TEMPLATE_BLOCKS = ".tribe-events-schedule, .tribe-block, .fusion-privacy-placeholder"

/** The plugin's largest page, so a programme takes the fewest requests. */
private const val TEC_PER_PAGE = 50

/**
 * How far back a venue that maps exhibitions asks for events. The API filters on the start, so a
 * run leaves a plain response on its opening day. Alte Münze's longest run since 2025 is 89 days.
 * A venue of single nights passes none: the past events would only cost pages (#4544).
 */
val TEC_RUNNING_LOOKBACK: Period = Period.ofDays(120)

/** One page of the events endpoint: its events, mapped, and the API's own cursor to the next page, or null on the last. */
data class TecPage(
    val events: List<ScrapedEvent>,
    val nextPageUrl: String?
)

/**
 * Parses one page of the events endpoint, mapping each event with [toEvent]. A body that does
 * not parse is an empty last page, so the walk keeps the pages it already read. An event that
 * fails to map is skipped with a warning.
 */
fun parseTecPage(
    json: String,
    source: EventSource,
    toEvent: (JsonNode) -> ScrapedEvent?
): TecPage {
    val root =
        try {
            SCRAPER_JSON.readTree(json)
        } catch (e: JacksonException) {
            logger.warn(e) { "${source.name} events page is not parseable JSON" }
            return TecPage(events = emptyList(), nextPageUrl = null)
        }
    val events =
        root.path("events").tecNodes().mapSkippingFailures(logger, "${source.name} event") { event ->
            toEvent(event)
        }
    return TecPage(events, root.stringOrNull("next_rest_url"))
}

/**
 * Walks the events endpoint at [url] from its first page, fifty events a page, following the
 * API's `next_rest_url` up to [maxPages]. The cursor carries the date window the first page
 * chose; a hand-built `page=2` without it answers 404.
 */
private suspend fun ApiClient.walkTecEvents(
    source: EventSource,
    url: String,
    maxPages: Int,
    scrapePage: (String) -> TecPage
): WalkedListing<ScrapedEvent> {
    val firstUrl = "$url${url.querySeparator()}per_page=$TEC_PER_PAGE"
    val fetchPage: suspend (String) -> TecPage = { scrapePage(fetchJson(it)) }
    return walkListingPages(source, fetchPage(firstUrl), firstUrl, maxPages, fetchPage) { page, _ -> ListingPage(page.events, page.nextPageUrl) }
}

/**
 * Base class for a venue on The Events Calendar: walk its events endpoint with [walkTecEvents] and
 * return every page's events. The API sends no validators, so every run is a [ImportResult.Success].
 * [maxPages] is the runaway guard; [venueName] is how the log line names the source. With
 * [runningLookback] the walk starts that far before today, and `dropPastEvents` removes what has
 * ended at the upsert.
 */
abstract class AbstractTecImporter(
    private val apiClient: ApiClient,
    private val venueName: String,
    private val scrapePage: (String) -> TecPage,
    private val maxPages: Int,
    private val runningLookback: Period? = null,
    private val clock: Clock = Clock.system(BERLIN)
) : EventImporter {
    // javaClass.name, so the log names the concrete importer rather than this base.
    private val importLogger = KotlinLogging.logger(javaClass.name)

    /** The endpoint has no default end date, and a failed page or the page cap makes the walk incomplete, which skips the cleanup (#5028). */
    final override val listsWholeProgramme: Boolean = true

    /** Every page's events at once, for a rule that compares two events the walk may have read on different pages. */
    protected open fun combine(events: List<ScrapedEvent>): List<ScrapedEvent> = events

    final override suspend fun importEvents(
        url: String,
        etag: String?,
        lastModified: String?
    ): ImportResult {
        val listing = apiClient.walkTecEvents(eventSource, windowedUrl(url), maxPages, scrapePage)
        val events = combine(listing.items)
        importLogger.info { "Scraped ${events.size} event(s) from $venueName across ${listing.pages} page(s)" }
        return ImportResult.Success(events = events, etag = null, lastModified = null, complete = listing.complete)
    }

    private fun windowedUrl(url: String): String = runningLookback?.let { "$url${url.querySeparator()}start_date=${LocalDate.now(clock).minus(it)}" } ?: url
}

/** The local `start_date` or `end_date`, or null when missing or malformed. */
fun JsonNode.tecDateTime(field: String): LocalDateTime? =
    stringOrNull(field)?.let {
        try {
            LocalDateTime.parse(it, MYSQL_DATE_TIME)
        } catch (_: DateTimeParseException) {
            null
        }
    }

/**
 * The event's `sourceId`: the [slug], and for one date of a recurring event the date its URL adds.
 * TEC Pro gives every date of a recurring event the same `slug`, and a URL that appends the date
 * and, for two shows a day, a number (`/event/<slug>/2026-05-30/2/`). Those segments join the key
 * (`<slug>-2026-05-30-2`), so the dates stay apart. An event without them keeps the bare slug. The
 * rule reads one entry only, so a series down to its last date keeps the key it had.
 */
fun JsonNode.tecSourceId(
    source: EventSource,
    slug: String
): String {
    val segments = stringOrNull("url")?.let(::urlPathSegments).orEmpty()
    val slugAt = segments.indexOfFirst { it.equals(slug, ignoreCase = true) }
    val occurrence =
        segments
            .drop(slugAt + 1)
            .takeWhile { it.matches(TEC_OCCURRENCE_DATE) || it.matches(TEC_OCCURRENCE_NUMBER) }
            .takeIf { slugAt >= 0 && it.firstOrNull()?.matches(TEC_OCCURRENCE_DATE) == true }
            .orEmpty()
    return (listOf("${source.sourceIdPrefix}$slug") + occurrence).joinToString("-")
}

/** The date segment TEC Pro appends to a recurring event's URL. */
private val TEC_OCCURRENCE_DATE = Regex("""\d{4}-\d{2}-\d{2}""")

/** The number TEC Pro appends after the date for a second show the same day. */
private val TEC_OCCURRENCE_NUMBER = Regex("""\d+""")

/** The non-empty segments of [url]'s raw path, percent-encoded as the API's `slug` is, or none for a URL that does not parse. */
private fun urlPathSegments(url: String): List<String> =
    try {
        URI(url)
            .rawPath
            .orEmpty()
            .split('/')
            .filter { it.isNotEmpty() }
    } catch (_: URISyntaxException) {
        emptyList()
    }

/** A text field with the HTML entities WordPress leaves in titles and taxonomy names decoded. */
fun JsonNode.tecText(field: String): String? = stringOrNull(field)?.let(::decodeHtmlEntities)?.blankToNull()

/**
 * The `description` HTML as text. Parsed, not stripped, so an embedded `<script>` widget leaves no code behind.
 * The block editor's event template embeds the plugin's own date, price, venue and calendar-export blocks, which go.
 *
 * With [keepMarkup] the text keeps its headings, bold and italic (#5983). Each venue opts in, because some bold only
 * their date and label lines; a venue that does reads the description's words through `stripMarkupOrNull`.
 */
fun JsonNode.tecDescription(keepMarkup: Boolean = false): String? =
    stringOrNull("description")
        ?.let { html ->
            Jsoup
                .parseBodyFragment(html)
                .body()
                .apply { select(TEC_TEMPLATE_BLOCKS).remove() }
                .descriptionText(keepMarkup)
        }

/** The featured image's full-size URL. */
fun JsonNode.tecImageUrl(): String? = path("image").stringOrNull("url")

/** The decoded `name` of each entry in `categories` or `tags`. */
fun JsonNode.tecTermNames(field: String): List<String> = path(field).tecNodes().mapNotNull { it.tecText("name") }

/** The decoded name of each organizer. */
fun JsonNode.tecOrganizerNames(): List<String> = path("organizer").tecNodes().mapNotNull { it.tecText("organizer") }

/** An array node's elements; nothing for a missing or non-array field. */
private fun JsonNode.tecNodes(): List<JsonNode> = takeIf { it.isArray }?.toList().orEmpty()
