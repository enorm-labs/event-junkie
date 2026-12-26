package de.norm.events.scraper

import java.time.Duration

/**
 * Contract for venue-specific event importers.
 *
 * Each implementation owns the full fetch → parse pipeline for a specific
 * venue's website. Implementations are registered as Spring beans and
 * dispatched by their [eventSource] property, which must match an
 * [EventSource] enum value.
 *
 * Importers own all HTTP fetching, both overview and detail pages, keeping I/O in one place.
 * HTML parsing is delegated to `*OverviewPageScraper` and `*DetailPageScraper` classes that
 * operate on a parsed Jsoup Document and perform no I/O themselves — which is what makes a
 * scraper testable against a saved snapshot.
 */
interface EventImporter {
    /** The event source this importer handles; `EventImportService` dispatches on it. */
    val eventSource: EventSource

    /**
     * Whether one [importEvents] run returns the venue's whole standing programme: no page cap, no
     * month walk, no horizon. True opens the stale cleanup past the scrape's last date (#1974). A
     * wrong true deletes real events beyond what was fetched on every run, so it is opt-in.
     */
    val listsWholeProgramme: Boolean get() = false

    /**
     * Whether a run fetches anything past the entry page: detail pages, later listing pages, month
     * pages. True makes `EventImportService` fetch unconditionally, because the entry page's ETag or
     * Last-Modified says nothing about those pages, and a 304 on it would skip them all (#2020).
     */
    val fetchesBeyondEntryPage: Boolean get() = false

    /**
     * The longest a full run may take, when that is longer than `app.scheduling.staleness-timeout`. The staleness guard
     * resets a RUNNING source only past the larger of the two, so a slow but live run is not marked FAILED (#7354). Null
     * keeps the global timeout.
     */
    val maxRunDuration: Duration? get() = null

    /**
     * Imports events from the venue's website: fetches the overview page, parses its listings, and
     * optionally fetches detail pages for enrichment. [etag] and [lastModified] make the fetch
     * conditional.
     *
     * @return an [ImportResult] with the scraped events and fresh cache headers, or
     *   [ImportResult.NotModified] when the page has not changed.
     */
    suspend fun importEvents(
        url: String,
        etag: String? = null,
        lastModified: String? = null
    ): ImportResult
}

/**
 * Result of an [EventImporter.importEvents] call.
 */
sealed interface ImportResult {
    /** The page has not been modified since the last fetch (304 response). */
    data object NotModified : ImportResult

    data class Success(
        val events: List<ScrapedEvent>,
        /** New ETag header from the response, if present. */
        val etag: String?,
        /** New Last-Modified header from the response, if present. */
        val lastModified: String?,
        /** Discarded for want of a date (#982). Zero means "not measured", not "none dropped". */
        val droppedUnresolvedDate: Int = 0,
        /** False when a page that holds events failed to load, which skips the stale cleanup (#1980). */
        val complete: Boolean = true,
        /**
         * The `sourceId`s of rows the listing named but the run dropped for want of a date (#4793) or of
         * a confirmed venue (#5474), because their own page did not load. The stale cleanup keeps their
         * stored events.
         */
        val spared: Set<String> = emptySet(),
        /**
         * Pages the run read and could not parse: a 200 whose markup no longer holds what the parser looks for (#7418).
         * Such a run still succeeds, so this is the only trace of it; `ej-source-page-unparsed` reads the streak.
         */
        val unparsedPages: Int = 0
    ) : ImportResult
}
