package de.norm.events.importing

import de.norm.events.event.EventEntity
import de.norm.events.event.PinnedField
import de.norm.events.scraper.LogFields
import de.norm.events.scraper.ScrapedEvent
import io.github.oshai.kotlinlogging.KLogger
import io.github.oshai.kotlinlogging.Level
import java.time.Clock
import java.time.LocalDate

/**
 * What [EventUpsertService.upsertAndCleanup] keeps from a stored row over the scrape: the detail a failed page lost, an
 * exhibition run's opening, and the fields an enrichment source filled (ADR-043). Logs under the service's
 * [logger], so one source's import stays one logger. [BuiltRowKeeping] does the same on the built row.
 */
internal class StoredFieldKeeping(
    /** The fields enrichment sources filled, which this import keeps where it has none (ADR-043). */
    private val enrichmentRepository: EventEnrichmentRepository,
    private val clock: Clock,
    private val logger: KLogger
) {
    /**
     * Fills the empty fields of each [ScrapedEvent.detailUnavailable] row from its stored row. Runs
     * before the entities are built, so the genre tags sync from the kept genre too (#2421).
     */
    fun keepStoredDetail(
        scrapedEvents: List<ScrapedEvent>,
        existingBySourceId: Map<String, EventEntity>,
        eventSourceId: Long
    ): List<ScrapedEvent> {
        val filled =
            scrapedEvents.map { scraped ->
                val stored = existingBySourceId[scraped.sourceId]?.takeIf { scraped.detailUnavailable }
                if (stored != null) scraped.withGapsFromStored(stored) else scraped
            }
        val kept = scrapedEvents.count { it.detailUnavailable && it.sourceId in existingBySourceId }
        if (kept > 0) {
            logger.info { "Kept the stored detail fields of $kept event(s) on event source $eventSourceId: their detail page yielded nothing" }
        }
        return filled
    }

    /**
     * Keeps the stored opening of each run whose listing dropped the days already over
     * ([withStoredOpening]). Runs before the entities are built, so the slug keeps its date too (#2940).
     */
    fun keepStoredOpenings(
        scrapedEvents: List<ScrapedEvent>,
        existingBySourceId: Map<String, EventEntity>,
        eventSourceId: Long
    ): List<ScrapedEvent> {
        val today = LocalDate.now(clock)
        val kept =
            scrapedEvents.map { scraped ->
                existingBySourceId[scraped.sourceId]?.let { scraped.withStoredOpening(it, today) } ?: scraped
            }
        val moved = kept.zip(scrapedEvents).count { (keptEvent, scraped) -> keptEvent.eventDate != scraped.eventDate }
        if (moved > 0) logger.info { "Kept the stored opening of $moved run(s) on event source $eventSourceId: the listing dropped their past days" }
        return kept
    }

    /** The fields enrichment sources filled on [existing], by event id (ADR-043). Empty for almost every event. */
    suspend fun enrichedFields(existing: Collection<EventEntity>): Map<Long, Set<PinnedField>> =
        enrichmentRepository
            .findByEventIds(existing.mapNotNull { it.id })
            .groupBy({ it.eventId }, { PinnedField.of(it.fields) })
            .mapValues { (_, sets) -> sets.flatten().toSet() }

    /**
     * Takes each enriched field that this source now sets off its record: the main source's value won,
     * and the page stops crediting the enrichment source for it (ADR-043).
     */
    suspend fun releaseEnriched(
        existingBySourceId: Map<String, EventEntity>,
        enriched: Map<Long, Set<PinnedField>>,
        ownFields: Map<String, Set<PinnedField>>
    ) {
        existingBySourceId.forEach { (sourceId, stored) ->
            val id = stored.id ?: return@forEach
            val won = enriched[id].orEmpty().filter { it in ownFields[sourceId].orEmpty() }
            if (won.isNotEmpty()) {
                enrichmentRepository.release(id, won.mapTo(mutableSetOf()) { it.key })
                logger.info { "The main source set ${won.joinToString { it.key }} on event $id, which an enrichment source had filled" }
            }
        }
    }
}

/**
 * The join tables of each event that an enrichment source filled and this source leaves empty:
 * they keep their stored rows (ADR-043), by `sourceId` as the association sync keys them.
 */
internal fun keptEnrichedTables(
    existingBySourceId: Map<String, EventEntity>,
    enriched: Map<Long, Set<PinnedField>>,
    ownFields: Map<String, Set<PinnedField>>
): Map<String, Set<PinnedField>> =
    existingBySourceId
        .mapValues { (sourceId, stored) ->
            enriched[stored.id].orEmpty().filter { !it.isColumn && it !in ownFields[sourceId].orEmpty() }.toSet()
        }.filterValues { it.isNotEmpty() }

/**
 * How many pinned columns the source would have changed on rows matched by `sourceId`, each
 * logged at DEBUG (ADR-042). [sourceRows] are the rows as the source alone would write them.
 */
internal fun KLogger.keptColumnPins(
    sourceRows: List<Pair<ScrapedEvent, EventEntity>>,
    existingBySourceId: Map<String, EventEntity>
): Int =
    sourceRows.sumOf { (scraped, row) ->
        val stored = existingBySourceId[scraped.sourceId]
        val overridden = stored?.let { PinnedField.of(it.pinnedFields).filter { field -> field.differs(row, it) } }.orEmpty()
        overridden.forEach { field ->
            at(Level.DEBUG) {
                message = "Kept the pinned ${field.key} of event '${stored?.title}': the source would change it"
                payload = mapOf(LogFields.EVENT_ID to stored?.id, LogFields.EVENT_SOURCE_ID to scraped.sourceId)
            }
        }
        overridden.size
    }

/**
 * [this] with each column an enrichment source filled on [stored] kept from it, where this row has
 * none of its own (ADR-043). A value of its own wins.
 */
internal fun EventEntity.keepEnriched(
    stored: EventEntity?,
    enriched: Map<Long, Set<PinnedField>>
): EventEntity {
    val fields = stored?.id?.let { enriched[it] } ?: return this
    return fields.filter { it.isColumn && it.isEmptyOn(this) }.fold(this) { row, field -> field.takeFrom(row, stored) }
}

/**
 * What one import keeps from the stored row on each row it built. The start time is kept here and not on the scraped
 * event: there it would count as the source's own and end an enrichment source's credit for it.
 */
internal class BuiltRowKeeping(
    private val enriched: Map<Long, Set<PinnedField>>,
    private val today: LocalDate
) {
    private var startsKept = 0

    fun keep(
        row: EventEntity,
        stored: EventEntity?
    ): EventEntity {
        val filled = PinnedField.keepPinned(row, stored).keepEnriched(stored, enriched)
        val started = filled.keepStartedTime(stored, today)
        if (started.startTime != filled.startTime) startsKept++
        return started.endingAfterStart()
    }

    fun logStarts(
        logger: KLogger,
        eventSourceId: Long
    ) {
        if (startsKept > 0) logger.info { "Kept the stored start time of $startsKept begun event(s) on event source $eventSourceId: the listing dropped it" }
    }
}

/**
 * [this] with the start time of [stored], when this row has none, the date stands still and the day has come. A listing can
 * drop the time once the night begins (#7884). A time the venue removes before the day is its change and stands.
 */
internal fun EventEntity.keepStartedTime(
    stored: EventEntity?,
    today: LocalDate
): EventEntity {
    val begun = stored != null && stored.eventDate == eventDate && eventDate <= today
    return if (startTime == null && begun) copy(startTime = stored.startTime) else this
}

/**
 * The enrichable fields this source sets itself on [row], the row it alone would write: a value in
 * a column, a lineup, a promoter, a genre. These are the fields where its value wins (ADR-043).
 */
internal fun ScrapedEvent.setsOf(row: EventEntity): Set<PinnedField> =
    PinnedField.ENRICHABLE
        .filter { field ->
            when (field) {
                PinnedField.LINEUP -> artists.isNotEmpty()
                PinnedField.PROMOTERS -> promoters.isNotEmpty()
                PinnedField.GENRES -> row.genre != null
                else -> !field.isEmptyOn(row)
            }
        }.toSet()
