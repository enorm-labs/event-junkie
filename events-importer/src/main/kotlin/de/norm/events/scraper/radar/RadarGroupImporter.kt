package de.norm.events.scraper.radar

import de.norm.events.common.runCatchingCancellable
import de.norm.events.scraper.ApiClient
import de.norm.events.scraper.EventImporter
import de.norm.events.scraper.ImportResult
import de.norm.events.scraper.LogFields
import de.norm.events.scraper.ScrapeFailureReason
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.hasFreeEntryPhrase
import de.norm.events.scraper.scrapeFailureReason
import io.github.oshai.kotlinlogging.KotlinLogging
import io.github.oshai.kotlinlogging.Level
import java.time.LocalTime
import kotlin.time.TimeSource

/**
 * An importer for one radar.squat.net group, which is one venue's programme ([parseRadarEvents]).
 *
 * The configured `url` is the search API with the group's node id, the brackets encoded because
 * [ApiClient] hands it to `URI.create`: `…/api/1.2/search/events.json?facets%5Bgroup%5D%5B%5D=13&limit=500`.
 * One request returns the whole programme. The API sends validators, but [ApiClient] makes no
 * conditional request, so a run never answers [ImportResult.NotModified]. `robots.txt` asks for 20 s between
 * requests, which the throttle honours (#2171). A cold search can take more than 30 s, so the host
 * has a 60 s response timeout of its own (`app.scraper.host-response-timeouts`, #2840). A call that
 * times out logs how long it took, throttle wait included, as `elapsedMs` (#6049).
 *
 * A response whose `count` exceeds its rows fails the import and writes nothing. No group comes near
 * the `limit`, so a cut-short response is radar ignoring the group facet and returning its whole
 * search, and none of its rows can be trusted to be the venue's (#7190).
 *
 * A venue that reads a lineup overrides [lineup]. The default bills no one: radar titles name the
 * night ("Konzert", "Geburtstagsgeballer") far more often than an act.
 */
abstract class RadarGroupImporter(
    private val apiClient: ApiClient
) : EventImporter {
    private val logger = KotlinLogging.logger {}

    override val listsWholeProgramme: Boolean = true

    /** Whether the stored description keeps the body's bold, italic and headings (#6023); every reader still takes the plain one. */
    protected open val keepMarkup: Boolean = false

    /** The venue's name in log lines and warnings. */
    protected abstract val venueName: String

    /** The acts and the genre a row bills. */
    protected open fun lineup(event: RadarEvent): Lineup = Lineup()

    /** The row's times; a venue whose prose says more than radar's one time per night overrides it. */
    protected open fun times(event: RadarEvent): Times = Times(start = event.start.toLocalTime())

    /** The row's title; a venue whose titles name only the format ("Konzert") overrides it to name the bill. */
    protected open fun title(
        event: RadarEvent,
        lineup: Lineup
    ): String = event.title

    /** Whether a row is programme; a venue that files talks or theatre under other categories overrides it. */
    protected open fun isProgramme(event: RadarEvent): Boolean = isRadarProgramme(event)

    /** The row's event type; a venue whose radar category misnames its nights overrides it. */
    protected open fun eventType(event: RadarEvent): String? = event.eventType

    override suspend fun importEvents(
        url: String,
        etag: String?,
        lastModified: String?
    ): ImportResult {
        val listing = parseRadarEvents(fetch(url), venueName, ::isProgramme)
        if (listing.count > listing.rowsRead) {
            val message = "$venueName radar response holds ${listing.rowsRead} of ${listing.count} rows: radar ignored the group facet, so nothing is imported"
            logger.warn { message }
            error(message)
        }
        val events = listing.events.map { toScrapedEvent(it) }
        logger.info { "Scraped ${events.size} event(s) from $venueName (${listing.rowsRead} radar row(s) read)" }
        return ImportResult.Success(events = events, etag = null, lastModified = null)
    }

    private suspend fun fetch(url: String): String {
        val started = TimeSource.Monotonic.markNow()
        return runCatchingCancellable { apiClient.fetchJson(url) }
            .onFailure { e ->
                if (scrapeFailureReason(e) == ScrapeFailureReason.TIMEOUT) {
                    logger.at(Level.WARN) {
                        message = "$venueName radar call timed out"
                        cause = e
                        payload = mapOf(LogFields.URL to url, LogFields.ELAPSED_MS to started.elapsedNow().inWholeMilliseconds)
                    }
                }
            }.getOrThrow()
    }

    private fun toScrapedEvent(event: RadarEvent): ScrapedEvent {
        val lineup = lineup(event)
        val times = times(event)
        return ScrapedEvent(
            title = title(event, lineup),
            description = if (keepMarkup) event.markedDescription else event.description,
            eventType = eventType(event),
            eventDate = event.start.toLocalDate(),
            doorsTime = times.doors,
            startTime = times.start,
            endDate = event.end?.toLocalDate(),
            endTime = event.end?.toLocalTime(),
            sourceUrl = event.url,
            sourceId = "${eventSource.sourceIdPrefix}${event.nodeId}",
            genre = lineup.genre,
            priceNote = event.price,
            free = hasFreeEntryPhrase(event.description),
            artists = lineup.artists
        )
    }

    /** What [lineup] reads off a row. */
    data class Lineup(
        val artists: List<ScrapedArtist> = emptyList(),
        val genre: String? = null
    )

    /** What [times] reads off a row. */
    data class Times(
        val start: LocalTime,
        val doors: LocalTime? = null
    )
}
