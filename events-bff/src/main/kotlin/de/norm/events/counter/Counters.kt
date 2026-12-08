package de.norm.events.counter

import de.norm.events.common.BERLIN
import de.norm.events.common.ClientKind
import de.norm.events.common.rethrowIfCancelled
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import java.net.URI
import java.time.Clock
import java.time.LocalDate
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.LongAdder

private val logger = KotlinLogging.logger {}

/** What a count on an event counts. The names are V335's CHECK. */
enum class EventCount { VIEW, TICKET_CLICK, SOURCE_CLICK }

/** What a count with no event counts. The names are V337's CHECK. */
enum class SiteCount { SEARCH_NO_RESULT, SHARE, ADD_TO_CALENDAR, CALENDAR_SUBSCRIBE, LISTEN_LINK }

/** A feature the site reports in use (#6196): only what never reaches the request log. */
enum class Feature(
    val count: SiteCount
) {
    SHARE(SiteCount.SHARE),
    ADD_TO_CALENDAR(SiteCount.ADD_TO_CALENDAR),
    CALENDAR_SUBSCRIBE(SiteCount.CALENDAR_SUBSCRIBE),
    LISTEN_LINK(SiteCount.LISTEN_LINK)
}

/**
 * Sums the counts of this replica in memory and adds them to `counters` once a minute (#482, #6196), so a view costs no write.
 *
 * Only a browser counts ([ClientKind]): a crawler would rank what it crawls. Nothing about the visitor is kept, not
 * even here: a key is an event, a day, a kind and a host. A replica that stops loses at most the last minute.
 */
@Component
class Counters(
    private val store: CounterStore,
    private val clock: Clock
) {
    private val events = ConcurrentHashMap<EventKey, LongAdder>()
    private val site = ConcurrentHashMap<SiteKey, LongAdder>()

    fun view(
        eventId: Long,
        userAgent: String?
    ) {
        if (counts(userAgent)) add(EventKey(eventId, today(), EventCount.VIEW, ""))
    }

    /** A click on [url], counted under its host. A link with no host counts nothing. */
    fun click(
        eventId: Long,
        kind: EventCount,
        url: String,
        userAgent: String?
    ) {
        require(kind != EventCount.VIEW) { "a click is a ticket or a source click" }
        val host = shopHost(url) ?: return
        if (counts(userAgent)) add(EventKey(eventId, today(), kind, host))
    }

    fun searchWithoutResult(userAgent: String?) = addSite(SiteCount.SEARCH_NO_RESULT, userAgent)

    fun feature(
        feature: Feature,
        userAgent: String?
    ) = addSite(feature.count, userAgent)

    // A failed write is logged and the job runs again; `rethrowIfCancelled` keeps a cancellation a cancellation.
    @Suppress("TooGenericExceptionCaught", "SuspendFunSwallowedCancellation")
    @Scheduled(fixedDelayString = "\${app.counters.flush-interval-ms:60000}")
    suspend fun flush() {
        val eventRows = drain(events)
        val siteRows = drain(site)
        if (eventRows.isEmpty() && siteRows.isEmpty()) return
        try {
            store.add(eventRows, siteRows)
            logger.debug { "Counters flushed ${eventRows.size} event row(s) and ${siteRows.size} site row(s)" }
        } catch (e: Exception) {
            rethrowIfCancelled()
            // The counts are lost rather than kept for the next minute: a database that refuses them for long would
            // otherwise grow this map without a bound.
            logger.warn(e) { "Counters lost ${eventRows.size} event row(s) and ${siteRows.size} site row(s): the write failed" }
        }
    }

    private fun add(key: EventKey) = events.computeIfAbsent(key) { LongAdder() }.increment()

    private fun addSite(
        kind: SiteCount,
        userAgent: String?
    ) {
        if (counts(userAgent)) site.computeIfAbsent(SiteKey(today(), kind)) { LongAdder() }.increment()
    }

    private fun today(): LocalDate = LocalDate.now(clock.withZone(BERLIN))

    private fun counts(userAgent: String?) = ClientKind.of(userAgent) == ClientKind.BROWSER

    private fun <K : Any> drain(map: ConcurrentHashMap<K, LongAdder>): Map<K, Long> =
        map.keys
            .mapNotNull { key ->
                map
                    .remove(key)
                    ?.sum()
                    ?.takeIf { it > 0 }
                    ?.let { key to it }
            }.toMap()

    data class EventKey(
        val eventId: Long,
        val day: LocalDate,
        val kind: EventCount,
        val shopHost: String
    )

    data class SiteKey(
        val day: LocalDate,
        val kind: SiteCount
    )

    companion object {
        /** The host without `www.`, lower case: `www.eventim.de` and `eventim.de` are one shop. */
        fun shopHost(url: String): String? =
            runCatching { URI(url.trim()).host }
                .getOrNull()
                ?.lowercase()
                ?.removePrefix("www.")
                ?.takeIf { it.isNotBlank() }
    }
}
