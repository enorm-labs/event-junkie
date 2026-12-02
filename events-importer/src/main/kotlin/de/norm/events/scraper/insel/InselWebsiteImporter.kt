package de.norm.events.scraper.insel

import de.norm.events.common.BERLIN
import de.norm.events.scraper.AcceptedLimitation
import de.norm.events.scraper.ApiClient
import de.norm.events.scraper.EventImporter
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.GATSBY_STATIC_QUERY_HASHES
import de.norm.events.scraper.ImportResult
import de.norm.events.scraper.LimitedAspect
import de.norm.events.scraper.LogFields
import de.norm.events.scraper.SCRAPER_JSON
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.ScrapedField
import de.norm.events.scraper.VenueLimitations
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.gatsbyPageDataUrl
import de.norm.events.scraper.gatsbyStaticQueryUrl
import de.norm.events.scraper.readEventPage
import de.norm.events.scraper.readTreeOrNull
import io.github.oshai.kotlinlogging.KotlinLogging
import io.github.oshai.kotlinlogging.Level
import kotlinx.coroutines.CancellationException
import org.springframework.stereotype.Component
import java.net.URI
import java.time.Clock
import java.time.LocalDate

/**
 * Website importer for Kulturhaus Insel Berlin, a Gatsby front end over DatoCMS whose homepage
 * is the programme (ADR-007 §"Selector Strategy" priority 1). The events are in a shared static
 * query, not the page's own `page-data.json`: Gatsby keys its artefact by a hash of the query
 * text (`/page-data/sq/d/3497155224.json`), neither guessable nor stable across a query edit, so
 * the hash is discovered: fetch the page's `page-data.json`, whose `staticQueryHashes` lists
 * every static query ([gatsbyPageDataUrl]), then hand each candidate to [InselApiScraper] until
 * one is the events query. That costs one extra request plus the candidates before the events
 * one (two of six at capture), where a pinned hash would break silently on the next
 * content-model change. No conditional request: the artefacts are regenerated on every rebuild.
 *
 * The listing names, dates and pictures each night; the venue's text, which carries the promoter,
 * the doors and start times and the ticket link, is on the night's own page (#5849). So
 * `sitemap.xml` is read once for the page paths ([InselEventPages]), and each upcoming night's
 * page-data once, which becomes its `sourceUrl`. A night whose page is missing or fails keeps the
 * listing's fields and is flagged, so the import keeps what its page stored last time, its start
 * time first: the listing's `time` is the doors time.
 *
 * @see InselApiScraper for the JSON parsing logic.
 * @see <a href="https://www.inselberlin.de/">Kulturhaus Insel Berlin</a>
 */
@Component
class InselWebsiteImporter(
    private val apiClient: ApiClient,
    /** Drops the past from the listing before any event page is read. Defaults to the system clock; override in tests. */
    clock: Clock = Clock.system(BERLIN)
) : EventImporter {
    private val logger = KotlinLogging.logger {}

    override val eventSource: EventSource = EventSource.INSEL
    override val listsWholeProgramme: Boolean = true
    override val fetchesBeyondEntryPage: Boolean = true

    private val apiScraper = InselApiScraper(clock)

    override suspend fun importEvents(
        url: String,
        etag: String?,
        lastModified: String?
    ): ImportResult {
        val events = fetchEvents(url)
        logger.info { "Scraped ${events.size} event(s) from Kulturhaus Insel Berlin" }

        // The artefacts' ETag / Last-Modified track the build; change detection relies on idempotent
        // upserts.
        return ImportResult.Success(events = events, etag = null, lastModified = null)
    }

    private suspend fun fetchEvents(url: String): List<ScrapedEvent> {
        val listing = programme(url) ?: return emptyList()
        val pages = eventPages(url)
        val events = listing.mapNotNull { node -> withEventPage(node, pages, url) }
        logger.info { "Read ${events.count { !it.detailUnavailable }} of ${events.size} Insel event page(s)" }
        return apiScraper.upcoming(events)
    }

    /**
     * Walks the page's static-query candidates and returns the entries of the first artefact that
     * is the programme query, or null.
     */
    private suspend fun programme(url: String): List<InselEventNode>? {
        val hashes = staticQueryHashes(apiClient.fetchJson(gatsbyPageDataUrl(url)))
        if (hashes.isEmpty()) {
            logger.warn { "Insel page-data lists no staticQueryHashes; no programme artefact to read" }
            return null
        }

        for (hash in hashes) {
            val listing = apiScraper.listing(apiClient.fetchJson(gatsbyStaticQueryUrl(url, hash)))
            if (listing != null) return listing
            logger.debug { "Insel static query $hash is not the programme artefact" }
        }
        logger.warn { "None of the ${hashes.size} Insel static queries carries the programme" }
        return null
    }

    /** The event pages `sitemap.xml` lists, by date; empty when it cannot be read, so every night is flagged. */
    @Suppress("TooGenericExceptionCaught") // Intentional: without the sitemap the listing still imports, flagged
    private suspend fun eventPages(url: String): Map<LocalDate, List<String>> {
        val sitemapUrl = URI.create(url).resolve(SITEMAP_PATH).toString()
        return try {
            InselEventPages.parse(apiClient.fetchJson(sitemapUrl))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.at(Level.WARN) {
                message = "Failed to read the Insel sitemap, keeping the stored event-page fields"
                cause = e
                payload = mapOf(LogFields.URL to sitemapUrl)
            }
            emptyMap()
        }
    }

    /** [node] as an event read with its own page, or flagged with the listing's fields; null when skipped. */
    private suspend fun withEventPage(
        node: InselEventNode,
        pages: Map<LocalDate, List<String>>,
        programmeUrl: String
    ): ScrapedEvent? {
        val pageUrl = InselEventPages.match(node, pages)
        val listed = apiScraper.event(node, pageUrl ?: programmeUrl) ?: return null
        if (pageUrl == null) {
            logger.warn { "No Insel event page for '${listed.title}' on ${listed.eventDate}, keeping the stored event-page fields" }
            return listed.flagged()
        }
        val page = readEventPage({ apiClient.fetchJson(gatsbyPageDataUrl(it)) }, listed, apiScraper::eventPage) ?: return listed.flagged()
        return apiScraper.event(node.withPage(page), pageUrl)
    }

    /** [this] marked as missing its page, whose start time stands over the listing's doors time. */
    private fun ScrapedEvent.flagged(): ScrapedEvent = copy(detailUnavailable = true, detailPageOwns = EVENT_PAGE_OWNS)

    /** The `staticQueryHashes` the page-data artefact lists, in the order Gatsby wrote them. */
    private fun staticQueryHashes(json: String): List<String> =
        SCRAPER_JSON
            .readTreeOrNull(json, logger) { "Failed to parse Insel page-data for its static-query hashes" }
            ?.path(GATSBY_STATIC_QUERY_HASHES)
            ?.mapNotNull { node -> node.asString("").blankToNull() }
            .orEmpty()

    private companion object {
        const val SITEMAP_PATH = "/sitemap.xml"

        /** What only the event page states: the start (the listing's time is the doors), and the acts its text bills. */
        val EVENT_PAGE_OWNS = setOf(ScrapedField.START_TIME, ScrapedField.ARTISTS)
    }
}

val INSEL_LIMITATIONS =
    VenueLimitations(
        EventSource.INSEL,
        AcceptedLimitation(
            LimitedAspect.PRICE,
            "the venue names no prices anywhere; only an Eintritt-frei note on the free Sunday matinées",
            verified = "2026-08-25"
        ),
        AcceptedLimitation(LimitedAspect.GENRE, "the venue publishes no genre, except a `/ <style> / <city>` title tail", verified = "2026-10-12"),
        AcceptedLimitation(
            LimitedAspect.START_TIME,
            "a night billed with a doors time only, as `Doors 19:00`, names no start, so it stores the doors time and no start",
            verified = "2026-10-02"
        ),
        AcceptedLimitation(LimitedAspect.CANCELLATION, "a dropped show is removed from the CMS rather than flagged", verified = "2026-08-25"),
        AcceptedLimitation(
            LimitedAspect.EVENT_TYPE,
            "the venue publishes no category, so a title that is an event name rather than an act is minted as a concert",
            verified = "2026-08-25"
        ),
        AcceptedLimitation(
            LimitedAspect.ARTISTS,
            "a support act billed without a colon reads as prose, so only a colon or a line-leading support marker is followed",
            verified = "2026-08-25"
        )
    )
