package de.norm.events.importing

import de.norm.events.common.BERLIN
import de.norm.events.event.EventChangeLog
import de.norm.events.event.EventContentStamp
import de.norm.events.event.EventEntity
import de.norm.events.event.EventRepository
import de.norm.events.event.EventSlugAliasStore
import de.norm.events.event.EventType
import de.norm.events.event.PinnedField
import de.norm.events.licence.SourceLicences
import de.norm.events.promoter.canonicalPromoterName
import de.norm.events.scraper.LogFields
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.dropPastEvents
import de.norm.events.scraper.foldIntoRuns
import de.norm.events.slug.SlugGenerator
import io.github.oshai.kotlinlogging.KotlinLogging
import io.github.oshai.kotlinlogging.Level
import kotlinx.coroutines.flow.toList
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.LocalDate

/**
 * The persistence pipeline for scraped events: deduplication, upsert, stale cleanup.
 * Association management is [AssociationSyncService]'s; the stale rows are [StaleEventCleanup]'s, the slug key
 * [EventSlugResolution]'s, and what a stored row keeps over the scrape [StoredFieldKeeping]'s. Called within a
 * transactional boundary managed by the caller.
 */
@Service
// Constructor injection, one parameter per collaborator.
@Suppress("LongParameterList")
class EventUpsertService(
    private val eventRepository: EventRepository,
    private val associationSyncService: AssociationSyncService,
    /**
     * Injected clock; Berlin in production, because a UTC "today" dropped last night one or two
     * hours late and out of step with the BFF (#299).
     */
    private val clock: Clock = Clock.system(BERLIN),
    private val performerTyping: PerformerTyping,
    private val contentStamp: EventContentStamp,
    /** The fields enrichment sources filled, which this import keeps where it has none (ADR-043). */
    enrichmentRepository: EventEnrichmentRepository,
    private val featureSync: EventFeatureSync,
    private val changeLog: EventChangeLog,
    private val actTitleCasing: ActTitleCasing,
    slugAliases: EventSlugAliasStore
) {
    private val logger = KotlinLogging.logger {}
    private val staleSweep = StaleEventCleanup(eventRepository, changeLog, clock, logger)
    private val slugs = EventSlugResolution(eventRepository, slugAliases, logger)
    private val storedFields = StoredFieldKeeping(enrichmentRepository, clock, logger)

    /**
     * Deduplicates, upserts and cleans up stale events for one source, within the caller's
     * transaction: drop events dated before today ([dropPastEvents]), deduplicate by generated slug,
     * remove stale future events, upsert by `sourceId`, sync associations
     * ([AssociationSyncService]).
     *
     * Cleanup before upsert, deliberately: `event.slug` is `UNIQUE` and derived from date + venue +
     * title, not `sourceId`, so a stale row can sit on the slug an incoming row needs. SO36 listed a
     * festival combi ticket (`so36:90006`) then a day-one ticket (`so36:93090`) with the same title
     * and date; with the upsert first, the `INSERT` hit the old row's slug and the `executeMany`
     * batch failed, taking all 111 SO36 events with it. Deleting first frees the slug, inside the
     * same transaction.
     *
     * @param scrapedEvents the raw events from the scraper; may contain duplicates.
     * @param staleCleanup how far [StaleEventCleanup.removeStaleEvents] reaches, or whether it runs at all.
     * @param spared the `sourceId`s [StaleEventCleanup.removeStaleEvents] keeps although the scrape lacks them: rows whose own page failed (#4793).
     * @param collapseStreak the source's collapsed runs in a row before this one, for [ScrapeCollapse] (#5934).
     * @return what the upsert did, split by operation. [UpsertOutcome.total] is what the source's
     * `lastEventCount` records.
     */
    @Suppress("LongParameterList") // One parameter per fact about the source; a holder would exist for this one call.
    suspend fun upsertAndCleanup(
        scrapedEvents: List<ScrapedEvent>,
        venueId: Long,
        venueSlug: String,
        eventSourceId: Long,
        licences: SourceLicences = SourceLicences.UNKNOWN_SOURCE,
        staleCleanup: StaleCleanup = StaleCleanup.WINDOWED,
        spared: Set<String> = emptySet(),
        collapseStreak: Int = 0
    ): UpsertOutcome {
        // Before the stale cleanup, or the stored run is not in this scrape and is deleted.
        val foldedEvents = foldIntoStoredRuns(scrapedEvents, eventSourceId).map { it.withoutVenueAsPromoter(venueSlug) }
        val upcomingEvents = dropPastEvents(foldedEvents, eventSourceId)
        val uniqueEvents = deduplicateScrapedEvents(upcomingEvents)
        // Cleanup BEFORE the upsert; the order is load-bearing (KDoc).
        val sweep = staleSweep.removeStaleEvents(uniqueEvents, eventSourceId, staleCleanup, spared, collapseStreak)
        return upsertEvents(uniqueEvents, venueId, venueSlug, eventSourceId, licences, sweep.removed)
            // Counted here rather than where they are dropped, because the tag needs the source slug and
            // this service holds only the numeric id (#982).
            .copy(
                droppedPast = foldedEvents.size - upcomingEvents.size,
                droppedDuplicate = upcomingEvents.size - uniqueEvents.size,
                collapse = sweep.collapse
            )
    }

    /**
     * Folds each day that names a stored run of this source ([ScrapedEvent.storedRunId]) into that
     * run, before the stale cleanup could delete the run as unlisted (#2575). A stored `SHOW` run
     * folds its performances only while it is not over, so a show back next season under the same
     * page starts afresh (#7586).
     */
    private suspend fun foldIntoStoredRuns(
        scrapedEvents: List<ScrapedEvent>,
        eventSourceId: Long
    ): List<ScrapedEvent> {
        val candidates = scrapedEvents.mapNotNullTo(mutableSetOf()) { it.storedRunId }
        val stored =
            if (candidates.isEmpty()) {
                emptyList()
            } else {
                eventRepository
                    .findBySourceIdIn(candidates)
                    .toList()
                    .filter { it.eventSourceId == eventSourceId }
            }
        val today = LocalDate.now(clock)
        val (shows, exhibitions) = stored.partition { it.eventType == EventType.SHOW.name }
        val storedRuns = exhibitions.mapTo(mutableSetOf()) { it.sourceId }
        val showRuns = shows.filter { !(it.endDate ?: it.eventDate).isBefore(today) }.mapTo(mutableSetOf()) { it.sourceId }
        if (storedRuns.isNotEmpty()) {
            val days = scrapedEvents.count { it.storedRunId in storedRuns }
            logger.info { "Folded $days day(s) into ${storedRuns.size} stored exhibition run(s) on event source $eventSourceId: their pages yielded nothing" }
        }
        if (showRuns.isNotEmpty()) {
            val performances = scrapedEvents.count { it.storedRunId in showRuns }
            logger.info { "Folded $performances performance(s) into ${showRuns.size} stored show run(s) on event source $eventSourceId: too few for a run" }
        }
        return scrapedEvents.foldIntoRuns(storedRuns, showRuns)
    }

    /**
     * Drops scraped events dated before today. Calendar-style sources publish the whole standing
     * programme, and [StaleEventCleanup.removeStaleEvents] never prunes past-dated rows, so re-importing would
     * resurrect them every run. Same-day events are kept: the cleanup window never starts before
     * today. Existing past rows are untouched, simply not re-upserted.
     */
    private fun dropPastEvents(
        scrapedEvents: List<ScrapedEvent>,
        eventSourceId: Long
    ): List<ScrapedEvent> =
        scrapedEvents.dropPastEvents(clock) { dropped ->
            logger.info { "Dropped $dropped past event(s) from event source $eventSourceId" }
        }

    /**
     * Upserts pre-deduplicated scraped events. An event whose `sourceId` exists is saved only when
     * business-relevant fields changed, avoiding UPDATEs and inflated `updated_at`; new events are
     * inserted. Associations are [AssociationSyncService]'s.
     *
     * @param removed the rows [StaleEventCleanup.removeStaleEvents] deleted in this run, for [StaleEventCleanup.recordDateMoves].
     * @return inserted / updated / skipped. Not extra work: the split was already computed for the
     * debug log, and `skipped` is the `unchanged` partition change detection produces (#415).
     */
    private suspend fun upsertEvents(
        incomingEvents: List<ScrapedEvent>,
        venueId: Long,
        venueSlug: String,
        eventSourceId: Long,
        licences: SourceLicences,
        removed: List<EventEntity>
    ): UpsertOutcome {
        val existingBySourceId =
            eventRepository
                .findBySourceIdIn(incomingEvents.map { it.sourceId })
                .toList()
                .associateBy { it.sourceId }
        val detailKept = storedFields.keepStoredDetail(incomingEvents, existingBySourceId, eventSourceId)
        val withStored = storedFields.keepStoredOpenings(detailKept, existingBySourceId, eventSourceId)
        val scrapedEvents = performerTyping.retype(withStored)

        val discriminators = slugDiscriminators(scrapedEvents)
        val enriched = storedFields.enrichedFields(existingBySourceId.values)
        val actTitles = actTitleCasing.titles(scrapedEvents)
        val fromSource = { scraped: ScrapedEvent, existing: EventEntity? ->
            val row = scraped.toEventEntity(venueId, venueSlug, eventSourceId, existing, discriminators[scraped.sourceId], licences)
            actTitles[scraped.sourceId]?.let { row.copy(title = it) } ?: row
        }
        val keep = { row: EventEntity, existing: EventEntity? -> PinnedField.keepPinned(row, existing).keepEnriched(existing, enriched).endingAfterStart() }
        val build = { scraped: ScrapedEvent, existing: EventEntity? -> keep(fromSource(scraped, existing), existing) }
        val sourceRows = scrapedEvents.map { scraped -> scraped to fromSource(scraped, existingBySourceId[scraped.sourceId]) }
        val columnPinsKept = logger.keptColumnPins(sourceRows, existingBySourceId)
        val candidates = sourceRows.map { (scraped, row) -> scraped to keep(row, existingBySourceId[scraped.sourceId]) }
        val resolved = slugs.resolveBySlug(candidates, existingBySourceId, eventSourceId, build)

        val entities = resolved.kept
        val (changed, unchanged) = partitionByChanged(entities, existingBySourceId, resolved.movedSourceIds)
        val savedChanged = if (changed.isNotEmpty()) eventRepository.saveAll(changed).toList() else emptyList()
        val savedEvents = savedChanged + unchanged

        val insertedRows = savedChanged.filter { it.sourceId !in existingBySourceId && it.sourceId !in resolved.movedSourceIds }
        staleSweep.recordDateMoves(removed, insertedRows, eventSourceId)
        recordChanges(changed, existingBySourceId, resolved.movedSourceIds, eventSourceId)
        slugs.keepFormerSlugs(savedChanged, existingBySourceId, eventSourceId)

        val ownFields = sourceRows.associate { (scraped, row) -> scraped.sourceId to scraped.setsOf(row) }
        val associations =
            associationSyncService.resolveAndSyncAssociations(savedEvents, scrapedEvents, keptEnrichedTables(existingBySourceId, enriched, ownFields))
        storedFields.releaseEnriched(existingBySourceId, enriched, ownFields)
        // After the associations, whose flag replace would drop the uncertain cues this adds (#2631).
        featureSync.sync(savedEvents, scrapedEvents)
        // After the join tables, so the lineup is hashed as stored (#2768).
        val contentChanged = contentStamp.restamp(savedEvents)
        if (contentChanged > 0) logger.info { "Moved the content stamp of $contentChanged event(s) on event source $eventSourceId" }
        val pinsKept = columnPinsKept + associations.pinsKept
        if (pinsKept > 0) logger.info { "Kept $pinsKept pinned field(s) the source would have changed on event source $eventSourceId" }

        // Only changed/new events are logged here; unchanged ones already are, in partitionByChanged.
        var inserted = 0
        changed.forEach { saved ->
            // A row matched by slug existed too, under the `sourceId` it is being renamed away from.
            val existed = existingBySourceId.containsKey(saved.sourceId) || saved.sourceId in resolved.movedSourceIds
            if (!existed) inserted++
            logger.at(Level.DEBUG) {
                message = "${if (existed) "Updated" else "Created"} event '${saved.title}'"
                payload = mapOf(LogFields.EVENT_ID to saved.id, LogFields.EVENT_SOURCE_ID to saved.sourceId)
            }
        }
        return UpsertOutcome(
            inserted = inserted,
            updated = changed.size - inserted,
            skipped = unchanged.size,
            droppedSlugConflict = resolved.droppedSlugConflict,
            pinsKept = pinsKept,
            touchedArtistIds = associations.touchedArtistIds
        )
    }

    /**
     * Logs what moved on the updated rows matched by `sourceId` (#2725), then prunes the source's
     * spent changes. A new row and one matched by slug log nothing here: the first has no stored row
     * ([StaleEventCleanup.recordDateMoves] covers one that replaces a removed row), and the second is the same event
     * under a new identity, which is not news to a visitor.
     */
    private suspend fun recordChanges(
        changed: List<EventEntity>,
        existingBySourceId: Map<String, EventEntity>,
        movedSourceIds: Set<String>,
        eventSourceId: Long
    ) {
        val pairs =
            changed.mapNotNull { written ->
                existingBySourceId[written.sourceId]?.takeIf { written.sourceId !in movedSourceIds }?.let { it to written }
            }
        val recorded = changeLog.record(pairs)
        if (recorded > 0) logger.info { "Logged $recorded change(s) to a date, time, status or venue on event source $eventSourceId" }
        changeLog.prune(eventSourceId, LocalDate.now(clock))
    }

    /**
     * Removes duplicate events from the scraped list, keeping a second sitting. Keyed on date +
     * title + start time (the venue is the same within one import). The start time separates the
     * same event published twice (SO36's combi ticket beside its day-one ticket, 19:30 both, first
     * wins) from two sittings of one production (Theater im Delphi's Schwanensee at 15:00 and
     * 20:00, both kept, [slugDiscriminators] giving each its own slug). No start time collapses to
     * one.
     *
     * A repeated `sourceId` collapses too, whatever the times say: `event.source_id` is `UNIQUE`,
     * and several scrapers key on the show and date rather than the session (Admiralspalast:
     * `admiralspalast:mamma-mia-…-2027-09-18`). Without this guard `saveAll` issues two UPDATEs to
     * one row, last write wins, and the slug flips every import. Recovering those sittings re-keys
     * that venue's whole history (#333).
     */
    private fun deduplicateScrapedEvents(events: List<ScrapedEvent>): List<ScrapedEvent> {
        val seenIds = mutableSetOf<String>()
        val seenKeys = mutableSetOf<String>()
        return events.filter { event ->
            val isNew = seenIds.add(event.sourceId) && seenKeys.add(dedupKey(event))
            if (!isNew) {
                logger.at(Level.WARN) {
                    message = "Skipping duplicate event '${event.title}' on ${event.eventDate}"
                    payload = mapOf(LogFields.EVENT_SOURCE_ID to event.sourceId)
                }
            }
            isNew
        }
    }

    /** Date + title + start time — see [deduplicateScrapedEvents] for why the time is in the key. */
    private fun dedupKey(event: ScrapedEvent): String =
        SlugGenerator.slugify("${event.eventDate}-${event.storedTitle()}") + "@" + event.startTime?.format(SLUG_TIME).orEmpty()

    /**
     * Partitions built entities into changed-or-new and identical to their database row, so only the
     * former are saved.
     *
     * @param movedSourceIds the `sourceId`s [EventSlugResolution.resolveBySlug] matched by slug rather than by identity.
     */
    private fun partitionByChanged(
        entities: List<EventEntity>,
        existingBySourceId: Map<String, EventEntity>,
        movedSourceIds: Set<String>
    ): Pair<List<EventEntity>, List<EventEntity>> {
        val changed = mutableListOf<EventEntity>()
        val unchanged = mutableListOf<EventEntity>()

        for (entity in entities) {
            // A renamed row is always written: the new `sourceId` has to reach the database even when
            // every other field stood still, or the next run matches it by slug again (#1719).
            val existing = if (entity.sourceId in movedSourceIds) null else existingBySourceId[entity.sourceId]
            if (existing == null || !entity.contentEquals(existing)) {
                changed.add(entity)
            } else {
                unchanged.add(entity)
                logger.debug { "Skipping unchanged event '${entity.title}' (sourceId=${entity.sourceId})" }
            }
        }

        if (unchanged.isNotEmpty()) {
            logger.info { "Skipped ${unchanged.size} unchanged event(s), saving ${changed.size} changed/new event(s)" }
        }

        return changed to unchanged
    }

    /**
     * Whether this entity has the same business-relevant content as [other]: audit fields (`id`,
     * `createdAt`, `updatedAt`) normalised, then data class `equals()`, so new fields are covered
     * automatically. An extension in the scraper module rather than an override on [EventEntity],
     * which would break Spring Data R2DBC identity semantics.
     */
    private fun EventEntity.contentEquals(other: EventEntity): Boolean = copy(id = other.id, createdAt = other.createdAt, updatedAt = other.updatedAt) == other
}

/**
 * What one source's upsert did, split the way `importer.events.written` is tagged. "42 events"
 * is the same number whether the venue published a fresh programme or nothing changed, and
 * telling those apart is the difference between a working importer and one silently scraping a
 * redesigned page (#415, ADR-015). `skipped` is change detection reporting that it worked.
 */
data class UpsertOutcome(
    /** Events that did not exist and were written. */
    val inserted: Int,
    /** Events that existed and whose content had changed. */
    val updated: Int,
    /** Events that existed and were byte-identical, so no UPDATE was issued. */
    val skipped: Int,
    /**
     * Scraped events discarded as already past (#982). Carried out because `importer.events.dropped`
     * is tagged by source slug, which `EventImportService` holds.
     */
    val droppedPast: Int = 0,
    /** Scraped events discarded as duplicates within one scrape (#982). */
    val droppedDuplicate: Int = 0,
    /**
     * Scraped events refused because another event already holds the slug they would need (#1719).
     * Rare, and a real conflict: two different events on one date with one title, which the
     * `event_slug_key` constraint exists to refuse.
     */
    val droppedSlugConflict: Int = 0,
    /** Pinned fields the source would have changed, kept as the operator set them (ADR-042). */
    val pinsKept: Int = 0,
    /**
     * The artist rows this run billed, created or found, for the MusicBrainz sweep that runs after
     * the commit over what the import touched (#1567).
     */
    val touchedArtistIds: Set<Long> = emptySet(),
    /** The scrape's collapse against the rows held, or `null` when it is none (#5934). */
    val collapse: ScrapeCollapse? = null
) {
    /**
     * Every event the run touched, what still reaches `event_source.last_event_count`.
     */
    val total: Int get() = inserted + updated + skipped

    /**
     * Everything the run threw away before writing. Not added to [total], which feeds
     * `event_source.last_event_count`: a dropped event holds nothing.
     */
    val dropped: Int get() = droppedPast + droppedDuplicate + droppedSlugConflict
}

/**
 * The event without a promoter credit that names its own venue: `Badehaus` crediting a Badehaus night says nothing the
 * venue does not. The same name crediting a night at another venue is a promoter and stays.
 */
internal fun ScrapedEvent.withoutVenueAsPromoter(venueSlug: String): ScrapedEvent =
    if (promoters.none { SlugGenerator.slugify(canonicalPromoterName(it)) == venueSlug }) {
        this
    } else {
        copy(promoters = promoters.filterNot { SlugGenerator.slugify(canonicalPromoterName(it)) == venueSlug })
    }
