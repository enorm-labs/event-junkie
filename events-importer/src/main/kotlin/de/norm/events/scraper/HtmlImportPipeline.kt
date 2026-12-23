package de.norm.events.scraper

import io.github.oshai.kotlinlogging.KLogger
import io.github.oshai.kotlinlogging.Level
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.jsoup.nodes.Document
import kotlin.time.Duration.Companion.seconds

/**
 * The one fetch orchestration behind [AbstractSinglePageWebsiteImporter], [AbstractTwoPageWebsiteImporter]
 * and [AbstractMonthPagesWebsiteImporter] (#4643). Each base describes its run as an [HtmlImport]; this
 * runs the steps in one order: entry page, listing, after-listing pass, second-language listing,
 * event pages, shared pages, fold, unconfirmed drop, undated drop. A step a base leaves out is
 * skipped. Every base gets the dateless-row retry and both drops.
 *
 * [logger] is the base's own, so every line still names the concrete importer.
 */
internal class HtmlImportPipeline(
    private val htmlFetcher: HtmlFetcher,
    private val logger: KLogger
) {
    suspend fun run(
        import: HtmlImport,
        url: String,
        etag: String?,
        lastModified: String?
    ): ImportResult {
        val entry =
            when (val mode = import.entry) {
                is HtmlImport.Entry.Conditional -> {
                    when (val fetched = htmlFetcher.fetch(url, etag, lastModified, mode.cookies)) {
                        is FetchResult.NotModified -> return ImportResult.NotModified
                        is FetchResult.Success -> fetched
                    }
                }

                HtmlImport.Entry.Unconditional -> {
                    FetchResult.Success(htmlFetcher.fetchDocument(url), etag = null, lastModified = null)
                }
            }
        val listing = import.readListing(entry.document, url)
        import.listedLine?.let { line -> logger.info { line(listing.events.size) } }
        val listed = import.afterListing(listing.events, entry.document, url)

        val translated =
            import.secondLanguageListing?.let { withSecondLanguageListing(htmlFetcher::fetchDocument, listed, entry.document, it) } ?: listed
        val enriched = import.eventPages?.let { readEventPages(translated, it) } ?: translated
        val folded = import.foldRuns(withSharedPages(htmlFetcher::fetchDocument, enriched, import.sharedPages))
        val (confirmed, unconfirmed) = dropUnconfirmedVenues(folded)
        val (events, undated) = dropUnresolvedDates(confirmed)
        import.doneLine?.let { line -> logger.info { line(events, listing) } }

        return ImportResult.Success(
            events = events,
            etag = entry.etag,
            lastModified = entry.lastModified,
            droppedUnresolvedDate = confirmed.size - events.size,
            complete = listing.complete,
            spared = unconfirmed + undated
        )
    }

    private suspend fun readEventPages(
        events: List<ScrapedEvent>,
        pages: HtmlImport.EventPages
    ): List<ScrapedEvent> =
        when (pages) {
            is HtmlImport.EventPages.Enrich -> events.flatMap { if (pages.hasEventPage(it)) enrichOrFlagged(it, pages) else listOf(it) }
            is HtmlImport.EventPages.Detail -> events.mapNotNull { parseDetailOrFallback(it, pages) }
        }

    /**
     * [event] enriched from its own page into one row or several, flagged as [withEventPageOrFlagged] flags it, or
     * none when the page drops it ([EventPageReader]). A row with no date without its page gets a second read
     * after [RETRY_PAUSE], as a detail page does. With
     * [HtmlImport.EventPages.Enrich.secondLanguage], the page's version in that language supplies the
     * second language, only where the page changed the event text: a listing teaser has no
     * counterpart there.
     */
    private suspend fun enrichOrFlagged(
        event: ScrapedEvent,
        pages: HtmlImport.EventPages.Enrich
    ): List<ScrapedEvent> {
        val attempts = if (event.eventDate == UNRESOLVED_EVENT_DATE) DATELESS_ATTEMPTS else 1
        repeat(attempts) { attempt ->
            val read =
                readEventPage(htmlFetcher::fetchDocument, event) { document ->
                    pages.reader.read(event, document)?.let {
                        ReadPage(
                            it,
                            pages.secondLanguage?.urlIn(document)
                        )
                    }
                }
            // Resolved after the read, outside the page's log context, so a venue's own line about the row carries no page URL.
            if (read != null) return read.withSecondLanguage(read.page.resolve(), event, pages.secondLanguage)
            if (attempt < attempts - 1) delay(RETRY_PAUSE)
        }
        return listOf(event.degraded(pages.owns))
    }

    /** The second-language page is read once, however many of the page's [rows] changed the text. */
    private suspend fun ReadPage.withSecondLanguage(
        rows: List<ScrapedEvent>,
        listed: ScrapedEvent,
        language: SecondLanguagePage?
    ): List<ScrapedEvent> {
        if (language == null || alternateUrl == null || rows.all { it.description == listed.description }) return rows
        val alt = readSecondLanguagePage(htmlFetcher::fetchDocument, alternateUrl, language.description)
        return rows.map { if (it.description == listed.description) it else it.withDescriptionAlt(alt) }
    }

    /** One event's page as read, and the URL of that page's version in the second language. */
    private class ReadPage(
        val page: ReadEventPage,
        val alternateUrl: String?
    )

    /**
     * Drops the rows still marked [ScrapedEvent.venueUnconfirmed]: their page did not load, and the
     * listing alone does not say whose night it is. Returns the kept events and the dropped
     * `sourceId`s, which the stale cleanup must not read as gone (#5474).
     */
    private fun dropUnconfirmedVenues(events: List<ScrapedEvent>): Pair<List<ScrapedEvent>, Set<String>> {
        val (unconfirmed, confirmed) = events.partition { it.venueUnconfirmed }
        unconfirmed.forEach { event ->
            logger.at(Level.WARN) {
                message = "Dropping '${event.title}': its page did not load and the listing does not name its venue; sparing its stored event"
                payload = mapOf(LogFields.URL to event.sourceUrl, LogFields.EVENT_SOURCE_ID to event.sourceId)
            }
        }
        return confirmed to unconfirmed.mapTo(mutableSetOf()) { it.sourceId }
    }

    /**
     * Drops events whose date is still the [UNRESOLVED_EVENT_DATE] sentinel after the merge: neither
     * the listing nor the event page supplied a real date (a dateless featured teaser whose detail page
     * was unavailable). Persisting these would produce a garbage slug and date, so they are discarded
     * with a warning rather than stored.
     *
     * Returns the kept events and the `sourceId`s of the dropped rows whose page did not load: the
     * listing still names those, so the stale cleanup must not read them as gone (#4793).
     */
    private fun dropUnresolvedDates(events: List<ScrapedEvent>): Pair<List<ScrapedEvent>, Set<String>> {
        val (resolved, unresolved) = events.partition { it.eventDate != UNRESOLVED_EVENT_DATE }
        unresolved.forEach { event ->
            logger.at(Level.WARN) {
                message =
                    if (event.detailUnavailable) {
                        "Dropping '${event.title}': its page did not load and the overview has no date; sparing its stored event"
                    } else {
                        "Dropping '${event.title}': no event date resolved from overview or detail page"
                    }
                payload = mapOf(LogFields.URL to event.sourceUrl, LogFields.EVENT_SOURCE_ID to event.sourceId)
            }
        }
        return resolved to unresolved.filter { it.detailUnavailable }.mapTo(mutableSetOf()) { it.sourceId }
    }

    /**
     * Degrades to the overview row when the detail page is unavailable — except for a row that has
     * no date without it (a Kulturhäuser featured teaser, #312), which is dropped rather than
     * degraded, so that one gets a second fetch after [RETRY_PAUSE] before the run gives up on it.
     * A degraded row is marked [ScrapedEvent.detailUnavailable], so the upsert keeps the fields the
     * detail page stored last time, and a dropped one is spared from the stale cleanup (#4793).
     * A detail page that files the event as out of scope drops the row, and the stale cleanup takes its stored event.
     */
    @Suppress("TooGenericExceptionCaught") // Intentional: degrade to overview data if detail page is unavailable
    private suspend fun parseDetailOrFallback(
        overview: ScrapedEvent,
        detail: HtmlImport.EventPages.Detail
    ): ScrapedEvent? {
        val attempts = if (overview.eventDate == UNRESOLVED_EVENT_DATE) DATELESS_ATTEMPTS else 1
        repeat(attempts) { attempt ->
            try {
                return mergeDetail(overview, detail)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val last = attempt == attempts - 1
                logger.at(Level.WARN) {
                    message =
                        when {
                            !last -> {
                                "Failed to fetch detail page for '${overview.title}', which has no date without it; retrying once"
                            }

                            attempts == DATELESS_ATTEMPTS -> {
                                "Failed to fetch detail page for '${overview.title}' again, which has no date without it; " +
                                    "dropping it and sparing its stored event from the stale cleanup"
                            }

                            else -> {
                                "Failed to fetch detail page for '${overview.title}', using overview data"
                            }
                        }
                    cause = e
                    payload = mapOf(LogFields.URL to overview.sourceUrl, LogFields.EVENT_SOURCE_ID to overview.sourceId)
                }
                if (!last) delay(RETRY_PAUSE)
            }
        }
        return overview.degraded(detail.owns)
    }

    private suspend fun mergeDetail(
        overview: ScrapedEvent,
        detail: HtmlImport.EventPages.Detail
    ): ScrapedEvent? {
        val detailDoc = htmlFetcher.fetchDocument(overview.sourceUrl)
        // The scope opens AFTER the fetch, deliberately: the fetch already writes `url` as a
        // payload field, and a line inside both would carry the key twice (#982). Everything
        // inside is the scraper's own parsing, which is what needed the URL and never had it.
        val page = LogContext.forPage(overview.sourceUrl)
        if (withContext(page) { detail.outOfScope(detailDoc) }) return null
        val parsed = withContext(page) { detail.scrape(detailDoc, overview.sourceUrl) } ?: return overview.degraded(detail.owns)
        val merged = detail.merge(parsed, overview)
        // Only beside the detail page's own text: the listing's teaser has no counterpart there.
        return if (parsed.description == null) merged else merged.withDescriptionAlt(secondLanguageText(detailDoc, detail.secondLanguage))
    }

    /** The event text of [detailDoc]'s version in [language], or null without one. */
    private suspend fun secondLanguageText(
        detailDoc: Document,
        language: SecondLanguagePage?
    ): String? =
        language?.let {
            it.urlIn(detailDoc)?.let { url -> readSecondLanguagePage(htmlFetcher::fetchDocument, url, it.description) }
        }

    private fun ScrapedEvent.degraded(owns: Set<ScrapedField>): ScrapedEvent = copy(detailUnavailable = true, detailPageOwns = owns)

    private companion object {
        /** Fetches for a row whose date lives only on its detail page. */
        const val DATELESS_ATTEMPTS = 2

        /** Long enough for a momentary refusal to pass; short enough not to stall the run. */
        val RETRY_PAUSE = 5.seconds
    }
}

/** One run of [HtmlImportPipeline], as a base describes it. */
@Suppress("LongParameterList") // One parameter per pipeline step, each optional and named at the call site
internal class HtmlImport(
    val entry: Entry,
    /** The listing from the entry page and its URL: one page, a page walk, or month pages. */
    val readListing: suspend (Document, String) -> Listing,
    /** Logged with the listing's event count, before any event page is read. */
    val listedLine: ((Int) -> String)? = null,
    /** The listing's events, the entry page and its URL, to the events the later steps read: a venue's own extra request. */
    val afterListing: suspend (List<ScrapedEvent>, Document, String) -> List<ScrapedEvent> = { events, _, _ -> events },
    val secondLanguageListing: SecondLanguageListing? = null,
    val eventPages: EventPages? = null,
    val sharedPages: SharedPages<*>? = null,
    val foldRuns: (List<ScrapedEvent>) -> List<ScrapedEvent> = { it },
    /** Logged at the end with the events kept and the listing as read. */
    val doneLine: ((List<ScrapedEvent>, Listing) -> String)? = null
) {
    /** How the entry page is fetched: with the source's validators and cookies, or unconditionally. */
    sealed interface Entry {
        class Conditional(
            val cookies: Map<String, String> = emptyMap()
        ) : Entry

        data object Unconditional : Entry
    }

    /** What the listing read: its events, the pages it took, and whether every page loaded. */
    class Listing(
        val events: List<ScrapedEvent>,
        val complete: Boolean,
        val pages: Int = 1
    )

    /** How each event's own page is read. */
    sealed interface EventPages {
        /**
         * The listing row read through [reader], for the rows [hasEventPage] accepts: enriched, flagged as
         * [withEventPageOrFlagged] flags it, or dropped.
         */
        class Enrich(
            val reader: EventPageReader<*>,
            val hasEventPage: (ScrapedEvent) -> Boolean,
            val owns: Set<ScrapedField>,
            val secondLanguage: SecondLanguagePage? = null
        ) : EventPages

        /**
         * The detail page parsed whole by [scrape] and merged over the row by [merge], with one retry
         * for a dateless row and the [secondLanguage] text beside a detail description. A page [outOfScope] drops the row.
         */
        class Detail(
            val scrape: (Document, String) -> ScrapedEvent?,
            val merge: (ScrapedEvent, ScrapedEvent) -> ScrapedEvent,
            val owns: Set<ScrapedField>,
            val secondLanguage: SecondLanguagePage?,
            /** True for a page that files its event as out of scope, which drops the row. */
            val outOfScope: (Document) -> Boolean
        ) : EventPages
    }
}
