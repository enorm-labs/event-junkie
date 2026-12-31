package de.norm.events.scraper

import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document

/**
 * Base class for a venue whose whole programme is one JSON response: fetch [requestUrl] through
 * [ApiClient], parse it with [scrape], return the events. [ApiClient] makes no conditional request,
 * so every run is a [ImportResult.Success] without validators, and idempotent `sourceId` upserts do
 * the change detection. The JSON counterpart of [AbstractSinglePageWebsiteImporter].
 *
 * [scrape] takes the body and the configured URL. [venueName] is how the log line names the source.
 * A venue whose feed links a page per event reads it through [eventPages]; rows that share one page set
 * [sharedPages]. A feed paged over several
 * responses, or one answered only to a POST, overrides [fetchBodies]; [scrape] reads each body.
 */
abstract class AbstractJsonApiImporter(
    protected val apiClient: ApiClient,
    private val venueName: String,
    private val scrape: (String, String) -> List<ScrapedEvent>
) : EventImporter {
    // javaClass.name, so the log names the concrete importer rather than this base.
    private val logger = KotlinLogging.logger(javaClass.name)

    /** The request for the configured [url]: the URL itself, or a query built on it. */
    protected open fun requestUrl(url: String): String = url

    /** The feed's response bodies for the configured [url]: one GET of [requestUrl] by default. */
    protected open suspend fun fetchBodies(url: String): List<String> = listOf(apiClient.fetchJson(requestUrl(url)))

    /** Each event's own page, read into the event after the feed; null for a venue whose feed is the whole record. */
    protected open val eventPages: JsonEventPages? = null

    /** The page that several rows share and the fetch that loads it, as a series' dates do; null for a venue whose rows have none. */
    protected open val sharedPages: Pair<DocumentFetch, SharedPages<*>>? = null

    /** A run that reads event pages cannot be skipped on the feed's validators. */
    override val fetchesBeyondEntryPage: Boolean get() = eventPages != null || sharedPages != null

    final override suspend fun importEvents(
        url: String,
        etag: String?,
        lastModified: String?
    ): ImportResult {
        val listing = fetchBodies(url).flatMap { body -> scrape(body, url) }
        val enriched = eventPages?.let { withEventPages(it.fetch, listing, it.owns, enrich = it.enrich) } ?: listing
        val events = sharedPages?.let { (fetch, pages) -> withSharedPages(fetch, enriched, pages) } ?: enriched
        logger.info { "Scraped ${events.size} event(s) from $venueName" }
        return ImportResult.Success(events = events, etag = null, lastModified = null)
    }
}

/**
 * The event pages of an [AbstractJsonApiImporter]: [fetch] loads one, and [enrich] reads it into the event or
 * returns null when it yields nothing. [owns] is as in [withEventPageOrFlagged].
 */
class JsonEventPages(
    internal val fetch: DocumentFetch,
    internal val owns: Set<ScrapedField> = emptySet(),
    internal val enrich: (ScrapedEvent, Document) -> ScrapedEvent?
)
