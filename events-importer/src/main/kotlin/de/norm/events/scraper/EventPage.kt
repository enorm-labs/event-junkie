package de.norm.events.scraper

import io.github.oshai.kotlinlogging.KotlinLogging
import io.github.oshai.kotlinlogging.Level
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import org.jsoup.nodes.Document

private val logger = KotlinLogging.logger {}

/**
 * [event] enriched from its own page by [enrich], or [event] flagged [ScrapedEvent.detailUnavailable]
 * when the page yields nothing. The flag makes the upsert keep the fields the page stored last time.
 * [eventPageOwns] names the fields the page supplies over the listing's; a stored value wins for those (#2505).
 * An importer that fetches event pages calls this, or [withEventPages] for a whole listing.
 */
suspend fun withEventPageOrFlagged(
    fetch: DocumentFetch,
    event: ScrapedEvent,
    eventPageOwns: Set<ScrapedField> = emptySet(),
    enrich: (Document) -> ScrapedEvent?
): ScrapedEvent = readEventPage(fetch, event, enrich) ?: event.copy(detailUnavailable = true, detailPageOwns = eventPageOwns)

/**
 * [events] enriched one by one from the page each links, through [withEventPageOrFlagged]. Only the
 * rows [hasEventPage] accepts are fetched; a null [enrich] reads no page at all, for a venue whose
 * listing is the whole record. [eventPageOwns] is as there.
 */
internal suspend fun withEventPages(
    fetch: DocumentFetch,
    events: List<ScrapedEvent>,
    eventPageOwns: Set<ScrapedField> = emptySet(),
    hasEventPage: (ScrapedEvent) -> Boolean = { true },
    enrich: ((ScrapedEvent, Document) -> ScrapedEvent?)?
): List<ScrapedEvent> {
    val read = enrich ?: return events
    return events.map { event ->
        if (hasEventPage(event)) withEventPageOrFlagged(fetch, event, eventPageOwns) { document -> read(event, document) } else event
    }
}

/**
 * [event]'s own page, fetched by [fetch] and read by [parse], or null when either fails or [parse] returns null.
 * [fetch] gives a parsed page or a raw body, as the venue publishes it.
 * A failure logs one `WARN` with the page URL and the event's source id. Use it only where a parsed
 * page can still drop the row; [withEventPageOrFlagged] covers every other case.
 */
@Suppress("TooGenericExceptionCaught") // Intentional: one broken event page must not fail the whole import
suspend fun <S : Any, T : Any> readEventPage(
    fetch: suspend (String) -> S,
    event: ScrapedEvent,
    parse: (S) -> T?
): T? =
    try {
        val document = fetch(event.sourceUrl)
        // After the fetch: the fetch and the WARN below write `url` as a payload, and a line cannot carry it twice (#982).
        withContext(LogContext.forPage(event.sourceUrl)) { parse(document) }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        logger.at(Level.WARN) {
            message = "Failed to read the event page for '${event.title}', keeping listing data"
            cause = e
            payload = mapOf(LogFields.URL to event.sourceUrl, LogFields.EVENT_SOURCE_ID to event.sourceId)
        }
        null
    }

/**
 * One event's page read in two steps, for a venue whose page can also drop its row. [parse] reads the
 * page inside its log context; null flags the row, as [withEventPageOrFlagged] flags it. [resolve]
 * then runs outside that context, so a venue's own line about the row carries no page URL. It
 * returns the enriched row, or null to drop it: a page that files the event as out of scope.
 * [rows] resolves one page into several rows, as a page that bills two shows of one night does.
 */
class EventPageReader<T : Any> private constructor(
    private val reader: (ScrapedEvent, Document) -> ReadEventPage?
) {
    constructor(
        parse: (ScrapedEvent, Document) -> T?,
        resolve: (ScrapedEvent, T) -> ScrapedEvent?
    ) : this(readThen(parse) { event, page -> listOfNotNull(resolve(event, page)) })

    internal fun read(
        event: ScrapedEvent,
        document: Document
    ): ReadEventPage? = reader(event, document)

    companion object {
        /** A page that only enriches: [enrich] null flags the row, and no row is dropped. */
        internal fun enriching(enrich: (ScrapedEvent, Document) -> ScrapedEvent?): EventPageReader<ScrapedEvent> =
            EventPageReader(enrich) { _, enriched -> enriched }

        /** A page that [resolve]s into any number of rows; an empty list drops the listing row. */
        fun <T : Any> rows(
            parse: (ScrapedEvent, Document) -> T?,
            resolve: (ScrapedEvent, T) -> List<ScrapedEvent>
        ): EventPageReader<T> = EventPageReader(readThen(parse, resolve))

        private fun <T : Any> readThen(
            parse: (ScrapedEvent, Document) -> T?,
            resolve: (ScrapedEvent, T) -> List<ScrapedEvent>
        ): (ScrapedEvent, Document) -> ReadEventPage? = { event, document -> parse(event, document)?.let { page -> ReadEventPage { resolve(event, page) } } }
    }
}

/** An event page [EventPageReader] has parsed, still to resolve into its rows, none when the page drops the row. */
internal fun interface ReadEventPage {
    fun resolve(): List<ScrapedEvent>
}

/**
 * [events] enriched from the pages they share: a performance listing whose rows link one page per
 * production. Each distinct [key] (the page URL by default) is fetched once, through its first row,
 * with [readEventPage]; [apply] copies the page onto every row that shares it, or returns null to drop
 * the row: a page that files the production as out of scope. A page that fails or
 * parses to null flags every one of its rows, as [withEventPageOrFlagged] flags one (#2518).
 * With [secondLanguage], each page's version in that language is fetched once more for its text.
 */
@Suppress("LongParameterList") // The page readers plus three optional knobs, each named at the call site
suspend fun <T : Any> enrichFromSharedPages(
    fetch: DocumentFetch,
    events: List<ScrapedEvent>,
    parse: (Document) -> T?,
    apply: (T, ScrapedEvent) -> ScrapedEvent?,
    pageOwns: Set<ScrapedField> = emptySet(),
    key: (ScrapedEvent) -> Any = ScrapedEvent::sourceUrl,
    secondLanguage: SecondLanguagePage? = null
): List<ScrapedEvent> {
    val groups = events.groupBy(key)
    logger.info { "Fetching ${groups.size} shared page(s) for ${events.size} event(s)" }
    val pages =
        groups.mapValues { (_, rows) ->
            readEventPage(fetch, rows.first()) { document ->
                parse(document)?.let { SharedPage(it, secondLanguage?.urlIn(document)) }
            }
        }
    val alternates = secondLanguage?.let { readAlternates(fetch, pages, it) }.orEmpty()
    return events.mapNotNull { event ->
        val page = pages[key(event)] ?: return@mapNotNull event.copy(detailUnavailable = true, detailPageOwns = pageOwns)
        apply(page.parsed, event)?.withDescriptionAlt(alternates[key(event)])
    }
}

/** One shared page as parsed, and the URL of its version in the second language. */
private class SharedPage<T>(
    val parsed: T,
    val alternateUrl: String?
)

/** The second-language text of each page that links a version in [language]. */
private suspend fun readAlternates(
    fetch: DocumentFetch,
    pages: Map<Any, SharedPage<*>?>,
    language: SecondLanguagePage
): Map<Any, String?> {
    val linked = pages.mapNotNull { (key, page) -> page?.alternateUrl?.let { key to it } }
    val texts = linked.associate { (key, url) -> key to readSecondLanguagePage(fetch, url, language.description) }
    logger.info { "Read ${texts.count { it.value != null }} of ${linked.size} ${language.hreflang} page(s) for the second language" }
    return texts
}
