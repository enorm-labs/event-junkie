package de.norm.events.importing

import de.norm.events.event.EventChangeLog
import de.norm.events.event.EventEntity
import de.norm.events.event.EventRepository
import de.norm.events.scraper.GRACE_ENDS
import de.norm.events.scraper.LogFields
import de.norm.events.scraper.ScrapedEvent
import io.github.oshai.kotlinlogging.KLogger
import io.github.oshai.kotlinlogging.Level
import kotlinx.coroutines.flow.toList
import java.time.Clock
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * The stale half of [EventUpsertService.upsertAndCleanup]: the rows a source no longer lists, and the date moves a re-keyed
 * `sourceId` hides. Logs under the service's [logger], so one source's import stays one logger.
 */
internal class StaleEventCleanup(
    private val eventRepository: EventRepository,
    private val changeLog: EventChangeLog,
    private val clock: Clock,
    private val logger: KLogger
) {
    /**
     * Removes future events previously imported from this source that are no longer listed. Past
     * events are always preserved.
     *
     * The window starts tomorrow, not today: many venues stop listing an event once the day begins,
     * so `today` would delete same-day events that are happening. A genuinely cancelled today-event
     * stays until it is past. One exception: before [GRACE_ENDS] (06:00) on [clock], a scrape that
     * lists an event dated today starts the window today. A nightly import after midnight runs
     * before the day's nights begin, and a venue that still lists one of them has not begun to drop
     * them, so a missing today-row is one the venue replaced (#5239). A scrape with no today-event
     * may come from a scraper that drops today's nights itself, so its window starts tomorrow.
     *
     * The window ends at the latest scraped date, so events on pages we did not fetch survive. An
     * [StaleCleanup.OPEN_ENDED] scrape has no such pages, and its window has no end: a far-future
     * date the venue dropped would otherwise stay until it passed (#1974). A
     * [StaleCleanup.SKIPPED] scrape lost a page that holds events, so an absence proves nothing
     * (#1980). A [spared] row is listed but was dropped because its own page failed, so only that
     * row is kept (#4793).
     *
     * A row the source re-keyed is not stale: a scraped event shares its date and normalised title,
     * under a `sourceId` no stored row carries. The row stays for [EventSlugResolution.resolveBySlug], which keeps its
     * `id` and so its RSVPs (#5434). A row whose date or title changed too is removed, and
     * [recordDateMoves] pairs a moved date with its insert.
     *
     * @param scrapedEvents the current scrape, for the date range and the set of known sourceIds.
     * @param eventSourceId the owning [EventSourceEntity]'s id, to query by FK.
     * @return the deleted rows.
     */
    suspend fun removeStaleEvents(
        scrapedEvents: List<ScrapedEvent>,
        eventSourceId: Long,
        staleCleanup: StaleCleanup,
        spared: Set<String>
    ): List<EventEntity> {
        if (scrapedEvents.isEmpty()) return emptyList()
        if (staleCleanup == StaleCleanup.SKIPPED) {
            logger.info { "Skipped the stale cleanup for event source $eventSourceId: the scrape is incomplete" }
            return emptyList()
        }

        val windowStart = staleWindowStart(scrapedEvents)
        val maxScrapedDate = scrapedEvents.maxOf { it.eventDate }
        val scrapedSourceIds = scrapedEvents.map { it.sourceId }.toSet()

        val existingEvents =
            if (staleCleanup == StaleCleanup.OPEN_ENDED) {
                eventRepository.findByEventSourceIdAndEventDateGreaterThanEqual(eventSourceId, windowStart)
            } else {
                eventRepository.findByEventSourceIdAndEventDateBetween(eventSourceId, fromDate = windowStart, toDate = maxScrapedDate)
            }.toList()

        val (kept, unlisted) = existingEvents.filter { it.sourceId !in scrapedSourceIds }.partition { it.sourceId in spared }
        if (kept.isNotEmpty()) {
            logger.info { "Kept ${kept.size} event(s) on event source $eventSourceId out of the stale cleanup: their pages failed to load" }
        }
        val storedSourceIds = existingEvents.mapTo(mutableSetOf()) { it.sourceId }
        val newlyKeyed = scrapedEvents.filter { it.sourceId !in storedSourceIds }
        val (rekeyed, staleEvents) = unlisted.partition { it.isRekeyedIn(newlyKeyed) }
        if (rekeyed.isNotEmpty()) {
            logger.info { "Kept ${rekeyed.size} event(s) on event source $eventSourceId for the slug match: listed under a new source id" }
        }

        if (staleEvents.isNotEmpty()) {
            val staleIds = staleEvents.mapNotNull { it.id }
            eventRepository.deleteByIdIn(staleIds)
            staleEvents.forEach { event ->
                logger.at(Level.INFO) {
                    message = "Removed stale event '${event.title}' on ${event.eventDate}"
                    payload = mapOf(LogFields.EVENT_ID to event.id, LogFields.EVENT_SOURCE_ID to event.sourceId)
                }
            }
            val window = if (staleCleanup == StaleCleanup.OPEN_ENDED) "from $windowStart, open-ended" else "from $windowStart to $maxScrapedDate"
            logger.info { "Removed ${staleEvents.size} stale event(s) no longer listed on event source $eventSourceId ($window)" }
        }
        return staleEvents
    }

    /**
     * Logs a moved date on a source whose `sourceId` carries the date (#3067): there a move arrives
     * as a stale removal plus an insert, which [EventUpsertService]'s change log never sees. [datesMovedByRekey] decides
     * which pairs are one event. The change lands on the inserted row and names the removed one, so the
     * BFF moves the RSVPs and notifications across (#4139). The `sourceSlug` comes from the run's log context.
     */
    suspend fun recordDateMoves(
        removed: List<EventEntity>,
        inserted: List<EventEntity>,
        eventSourceId: Long
    ) {
        if (removed.isEmpty() || inserted.isEmpty()) return
        val removedTitles = removed.mapTo(mutableSetOf()) { it.title.normalizedTitle() }
        if (inserted.none { it.title.normalizedTitle() in removedTitles }) return
        val today = LocalDate.now(clock)
        val remaining = eventRepository.findByEventSourceIdAndEventDateGreaterThanEqual(eventSourceId, today).toList()
        val pairs = datesMovedByRekey(removed, inserted, remaining, today)
        if (pairs.isEmpty()) return
        changeLog.record(
            pairs.map { (old, new) -> old.copy(id = new.id) to new },
            pairs.associate { (old, new) -> new.requiredId() to old.requiredId() }
        )
        logger.info { "Logged ${pairs.size} date move(s) across a re-keyed source id on event source $eventSourceId" }
    }

    /** The first day [removeStaleEvents] reaches: today before [GRACE_ENDS] when the scrape lists a today-event, else tomorrow (KDoc). */
    private fun staleWindowStart(scrapedEvents: List<ScrapedEvent>): LocalDate {
        val now = LocalDateTime.now(clock)
        val today = now.toLocalDate()
        val nightImport = now.toLocalTime() < GRACE_ENDS && scrapedEvents.any { it.eventDate == today }
        return if (nightImport) today else today.plusDays(1)
    }

    /**
     * A row the scrape still lists under a new `sourceId`, by date and normalised title. Deleting it
     * would give the event a new `id` and drop its RSVPs, so [EventSlugResolution.resolveBySlug] takes it instead (#1719,
     * #5434). [newlyKeyed] holds only the scraped events no stored row carries, so a cancelled second
     * sitting does not hide behind its listed twin.
     */
    private fun EventEntity.isRekeyedIn(newlyKeyed: List<ScrapedEvent>): Boolean {
        val title = title.normalizedTitle()
        return newlyKeyed.any { it.eventDate == eventDate && it.storedTitle().normalizedTitle() == title }
    }
}

/**
 * The removed and inserted rows of one import that are one event whose date moved (#3067), each as
 * the removed row beside the inserted one. A pair has one normalised title, a removed date after
 * [today], no other row with that title on either side or in [remaining], and two different dates.
 * One source is one venue, so the venue always matches.
 *
 * @param remaining the source's rows from [today] on, after the import.
 */
internal fun datesMovedByRekey(
    removed: List<EventEntity>,
    inserted: List<EventEntity>,
    remaining: List<EventEntity>,
    today: LocalDate
): List<Pair<EventEntity, EventEntity>> {
    val removedByTitle = removed.groupBy { it.title.normalizedTitle() }
    val insertedByTitle = inserted.groupBy { it.title.normalizedTitle() }
    return removedByTitle.mapNotNull { (title, olds) ->
        val old = olds.singleOrNull() ?: return@mapNotNull null
        val new = insertedByTitle[title]?.singleOrNull() ?: return@mapNotNull null
        val others = remaining.any { it.id != new.id && it.title.normalizedTitle() == title }
        if (others || !old.eventDate.isAfter(today) || old.eventDate == new.eventDate) null else old to new
    }
}

/** A title compared case-blind and with its whitespace collapsed. */
private fun String.normalizedTitle(): String = trim().replace(WHITESPACE, " ").lowercase()

private val WHITESPACE = Regex("\\s+")

/** How far one run's stale cleanup reaches ([EventUpsertService.upsertAndCleanup]). */
enum class StaleCleanup {
    /** From tomorrow (or today, before 06:00) to the scrape's last date: pages the run did not fetch keep their events. */
    WINDOWED,

    /** From tomorrow (or today, before 06:00), with no end: the scrape is the source's whole programme (#1974). */
    OPEN_ENDED,

    /** None: a page that holds events failed, so a missing event may still be listed (#1980). */
    SKIPPED
}
