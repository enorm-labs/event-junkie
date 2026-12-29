package de.norm.events.importing

import de.norm.events.scraper.RobotsCheck
import de.norm.events.scraper.RobotsRulesCache
import de.norm.events.scraper.describeFailure
import de.norm.events.scraper.scrapeFailureReason
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.withContext
import org.springframework.dao.OptimisticLockingFailureException
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.Instant

/**
 * The `event_source` status transitions of an import run (ADR-009): the claim to RUNNING, and the close to SUCCESS,
 * FAILED or MISCONFIGURED. [EventImportService] runs the pipeline and calls these. Each write runs outside the run's
 * transaction, so it always commits.
 */
@Service
class EventSourceStatusService(
    private val eventSourceRepository: EventSourceRepository,
    private val metrics: ImporterMetrics,
    /**
     * The `robots.txt` rules behind [RobotsTxtFilter][de.norm.events.scraper.RobotsTxtFilter], read again to record what they said about
     * this source's entry URL (#790). A map read, not a fetch: the filter has already read the file.
     */
    private val robotsRulesCache: RobotsRulesCache,
    private val clock: Clock = Clock.systemUTC()
) {
    private val logger = KotlinLogging.logger {}

    /** The sources a full run imports. */
    internal suspend fun enabledSources(): List<EventSourceEntity> = eventSourceRepository.findByEnabledTrue().toList()

    /**
     * Claims [source] for this run by moving it to RUNNING, or returns `null` when another run holds
     * the claim. A conditional UPDATE decided by the database ([EventSourceRepository.claimForImport]):
     * a read-then-save cannot serialize two callers queued on [EventImportService]'s semaphore. Gated on the version
     * [source] was read at, so it fails whenever the row changed since the read, which a status check
     * misses: a scheduler tick can read a source while IDLE and reach its claim after a manual trigger
     * has already imported it and left it SUCCESS again.
     *
     * The returned entity mirrors the claim in memory: the UPDATE touches exactly the four columns
     * reproduced here, and `version + 1` is the value persisted, so the closing save matches on the
     * first attempt. A source left RUNNING by a crashed run is released by
     * [ScheduledImportService.resetStuckSources] (default 30 minutes).
     */
    internal suspend fun claimForImport(source: EventSourceEntity): EventSourceEntity? {
        val sourceId = source.requiredId()
        val expectedVersion = requireNotNull(source.version) { "Cannot claim an event source without a version" }
        val claimedAt = Instant.now(clock)
        if (eventSourceRepository.claimForImport(sourceId, expectedVersion, claimedAt) == 0) {
            logger.info { "Skipping import of '${source.slug}': another run holds it or it has been imported since" }
            return null
        }
        return source.copy(
            status = ImportStatus.RUNNING.name,
            lastError = null,
            // Records when the import started, for the scheduler's staleness detection.
            lastImportAt = claimedAt,
            version = expectedVersion + 1
        )
    }

    /**
     * Closes a cancelled run as FAILED (#2286). In a cancelled coroutine every suspending write throws
     * at once, so the run logged its failure and left the source RUNNING for the staleness guard.
     * The write runs [NonCancellable]; then a cancellation of this coroutine propagates, and one that
     * only came from inside the import, with this coroutine still active, is an ordinary failure.
     */
    internal suspend fun recordCancellation(
        runningSource: EventSourceEntity,
        e: CancellationException
    ): Pair<ImportResultResponse, ImporterMetrics.RunOutcome> {
        val failed = withContext(NonCancellable) { recordFailure(runningSource, e) }
        currentCoroutineContext().ensureActive()
        return failed
    }

    /**
     * The streak in the log line, because one broken venue writes it once per attempt. Not "of
     * maxRetries": a source past its budget keeps running on its plain interval (#659). `retryCount`
     * is the value before [markFailed] adds this failure. The reason goes to the counter and to the
     * row alike (#708).
     */
    internal suspend fun recordFailure(
        runningSource: EventSourceEntity,
        e: Exception
    ): Pair<ImportResultResponse, ImporterMetrics.RunOutcome> {
        val error = describeFailure(e)
        logger.error(e) { "Import failed for source '${runningSource.slug}' (consecutive failures: ${runningSource.retryCount + 1}): $error" }
        val reason = scrapeFailureReason(e)
        metrics.recordScrapeFailure(runningSource.slug, reason)
        markFailed(runningSource, error, reason)
        return ImportResultResponse(sourceSlug = runningSource.slug, imported = false, eventCount = 0, error = error) to
            ImporterMetrics.RunOutcome.FAILED
    }

    /**
     * Closes a run that worked. `lastSuccessAt` is written only here; `lastImportAt` also by
     * [markFailed] and the claim, so it is a last-attempt time, and the pair keeps
     * `importer.source.last_success` correct across a failure (#415). A 304 is a working scraper.
     *
     * @param eventCount how many events the run read, or `null` for a 304, which carries the
     * previous count forward. `null` reaches the column only on a first attempt that is a 304,
     * impossible without an `etag` from an earlier one.
     * @param collapseStreak the run's [ScrapeCollapse.streak], or 0 when it did not collapse. A 304, an
     * enrichment run and an incomplete scrape carry the stored value forward (#5934).
     * @param unparsedPageStreak runs in a row that read a page they could not parse (#7418). A 304 and an
     * enrichment run carry the stored value forward.
     */
    @Suppress(
        // One parameter per column a run can change; every one but the count defaults to the stored value.
        "LongParameterList"
    )
    internal suspend fun markSuccess(
        source: EventSourceEntity,
        eventCount: Int?,
        newEtag: String? = source.etag,
        newLastModified: String? = source.lastModified,
        collapseStreak: Int? = source.collapseStreak,
        unparsedPageStreak: Int? = source.unparsedPageStreak
    ): EventSourceEntity {
        val robots = robotsRulesCache.check(source.url)
        return saveWithVersionConflictRetry(source) {
            val now = Instant.now(clock)
            it
                .copy(
                    status = ImportStatus.SUCCESS.name,
                    lastImportAt = now,
                    lastSuccessAt = now,
                    lastEventCount = eventCount,
                    lastError = null,
                    lastFailureReason = null,
                    etag = newEtag,
                    lastModified = newLastModified,
                    retryCount = 0,
                    collapseStreak = collapseStreak,
                    unparsedPageStreak = unparsedPageStreak
                ).withRobots(robots)
        }
    }

    /**
     * [reason] is the same constant the counter gets, kept on the row because the counter does not
     * survive a deploy and the row does (#708): the question "did the other sources fail the same way
     * in the same minute" is a `GROUP BY` over this column, and a log line cannot answer it.
     */
    private suspend fun markFailed(
        source: EventSourceEntity,
        error: String,
        reason: String
    ): EventSourceEntity {
        // Recorded on failure too: a source blocked by robots.txt fails every run, and the columns say
        // which of the two it is.
        val robots = robotsRulesCache.check(source.url)
        return saveWithVersionConflictRetry(source) {
            it
                .copy(
                    status = ImportStatus.FAILED.name,
                    lastImportAt = Instant.now(clock),
                    lastError = error.take(MAX_ERROR_LENGTH),
                    lastFailureReason = reason,
                    retryCount = it.retryCount + 1
                ).withRobots(robots)
        }
    }

    /**
     * Marks a source as misconfigured, a permanent error that never self-resolves. Does NOT
     * increment [EventSourceEntity.retryCount]; the scheduler skips MISCONFIGURED sources until a
     * manual retry resets them to IDLE.
     */
    internal suspend fun markMisconfigured(
        source: EventSourceEntity,
        error: String
    ): EventSourceEntity =
        saveWithVersionConflictRetry(source) {
            it.copy(
                status = ImportStatus.MISCONFIGURED.name,
                lastImportAt = Instant.now(clock),
                lastError = error.take(MAX_ERROR_LENGTH)
            )
        }

    /**
     * Saves [source] after applying [mutation], with one retry on [OptimisticLockingFailureException]:
     * [ScheduledImportService.resetStuckSources] can modify the row between the claim and
     * `markSuccess`/`markFailed` (ADR-009). On conflict the entity is re-fetched, [mutation]
     * re-applied, the save retried once; a second failure propagates to the next tick.
     */
    private suspend fun saveWithVersionConflictRetry(
        source: EventSourceEntity,
        mutation: (EventSourceEntity) -> EventSourceEntity
    ): EventSourceEntity =
        try {
            eventSourceRepository.save(mutation(source))
        } catch (e: OptimisticLockingFailureException) {
            val sourceId = source.requiredId()
            logger.warn(e) { "Optimistic locking conflict for source '${source.slug}' (id=$sourceId), re-fetching and retrying" }
            val freshSource =
                eventSourceRepository.findById(sourceId)
                    ?: error("Event source '${source.slug}' (id=$sourceId) disappeared during retry")
            eventSourceRepository.save(mutation(freshSource))
        }

    private companion object {
        const val MAX_ERROR_LENGTH = 1000
    }
}

/** Applies what the host's `robots.txt` said about a source's entry URL (#790). */
private fun EventSourceEntity.withRobots(check: RobotsCheck): EventSourceEntity =
    copy(
        robotsCheckedAt = check.checkedAt,
        robotsAllowed = check.allowed,
        robotsTxtUrl = check.robotsTxtUrl
    )
