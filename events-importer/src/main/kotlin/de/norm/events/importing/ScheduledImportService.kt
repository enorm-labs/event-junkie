package de.norm.events.importing

import de.norm.events.scraper.EventImporter
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.flow.toList
import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.dao.OptimisticLockingFailureException
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.Duration
import java.time.Instant
import kotlin.math.pow

/**
 * Periodic scheduler: a tick every 60 seconds finds due sources and delegates each to
 * [ImportJobLauncher], without waiting for it (#7845). Per-source `importIntervalMinutes`; retry with capped
 * exponential backoff, never exceeding six hours, and a source past its budget returns to its
 * normal interval rather than leaving the schedule; a source RUNNING past the staleness timeout, or past
 * its importer's [EventImporter.maxRunDuration] when that is longer, resets to FAILED; RUNNING and
 * MISCONFIGURED sources are skipped.
 *
 * `app.scheduling.enabled=false` disables it. The `@ConditionalOnProperty` below is belt and
 * braces beside [de.norm.events.SchedulingConfiguration]; it stays because removing the bean is
 * what keeps a test from reaching it by accident.
 */
@Service
@ConditionalOnProperty(name = ["app.scheduling.enabled"], havingValue = "true", matchIfMissing = true)
class ScheduledImportService(
    private val eventSourceRepository: EventSourceRepository,
    private val importJobLauncher: ImportJobLauncher,
    private val clock: Clock = Clock.systemUTC(),
    /** Configurable staleness timeout — sources stuck in RUNNING longer than this are reset to FAILED. */
    @Value($$"${app.scheduling.staleness-timeout:30m}")
    private val stalenessTimeout: Duration = DEFAULT_STALENESS_TIMEOUT,
    eventImporters: List<EventImporter> = emptyList()
) {
    private val logger = KotlinLogging.logger {}

    private val maxRunDurationBySourceType: Map<String, Duration> =
        eventImporters.mapNotNull { importer -> importer.maxRunDuration?.let { importer.eventSource.name to it } }.toMap()

    /**
     * Main tick, every 60 seconds. Spring Framework 7 supports `suspend` in `@Scheduled`, so no
     * `runBlocking`. `$$"..."` raises the interpolation threshold so `${...}` is literal.
     */
    @Scheduled(fixedDelayString = $$"${app.scheduling.tick-interval:60000}")
    suspend fun tick() {
        resetStuckSources()
        importDueSources()
    }

    /**
     * Starts every source that is due: `lastImportAt` + `importIntervalMinutes` in the past, with
     * exponential backoff for failed ones.
     */
    private suspend fun importDueSources() {
        // One timestamp for the whole tick, so every source is evaluated against the same moment.
        val now = Instant.now(clock)
        val candidates = eventSourceRepository.findDueForImport(now).toList()
        val dueSources = candidates.filter { isDue(it, now) }

        if (dueSources.isEmpty()) return

        // The tick does not wait for the runs. The launcher leaves out a source an earlier tick started, so a
        // tick with nothing new stays silent.
        val started = importJobLauncher.launchScheduled(dueSources)
        if (started.isNotEmpty()) logger.info { "Scheduler tick: started ${started.size} due source(s)" }
    }

    /**
     * Whether a source is due: never imported, or the interval has passed since the last. A
     * retrying source uses [retryInterval]; one whose budget is spent falls back to its plain
     * interval, which keeps it on the schedule (#659). `maxRetries` counts retries, not attempts:
     * the default 3 gives a daily source +6 h, +12 h and +18 h, and 0 gives none (#6952).
     */
    internal fun isDue(
        source: EventSourceEntity,
        now: Instant
    ): Boolean {
        // No history or IDLE (after a manual retry) is always due, so retry() triggers immediate pickup
        // without clearing lastImportAt.
        val lastImport = source.lastImportAt
        if (lastImport == null || source.status == ImportStatus.IDLE.name) return true

        val baseInterval = Duration.ofMinutes(source.importIntervalMinutes.toLong())
        val isRetrying =
            source.status == ImportStatus.FAILED.name &&
                source.retryCount > 0 &&
                source.retryCount <= source.maxRetries
        val effectiveInterval = if (isRetrying) retryInterval(baseInterval, source.retryCount) else baseInterval

        return now.isAfter(lastImport.plus(effectiveInterval))
    }

    /**
     * How long a retrying source waits: doubling per consecutive failure, capped at
     * [MAX_RETRY_INTERVAL] (#659). Doubling alone assumes a base interval in minutes; on the daily
     * default it waits longer than the healthy cadence (48 h, 96 h, 192 h), and a daily source that
     * failed went 47 hours before its next attempt. The cap makes the guarantee
     * interval-independent; sub-cap intervals keep their backoff.
     */
    private fun retryInterval(
        baseInterval: Duration,
        retryCount: Int
    ): Duration {
        val backoffMultiplier = 2.0.pow(retryCount.coerceAtMost(MAX_BACKOFF_EXPONENT)).toLong()
        return minOf(baseInterval.multipliedBy(backoffMultiplier), MAX_RETRY_INTERVAL)
    }

    /**
     * Resets sources stuck in RUNNING to FAILED, for imports that never completed (a crash, a
     * timeout without handling). Stale past [stalenessTimeout] (`app.scheduling.staleness-timeout`,
     * default 30m), or past the importer's [EventImporter.maxRunDuration] when that is longer (#7354).
     * The query takes the global cutoff, which every longer limit lies behind; the rest is filtered here.
     */
    private suspend fun resetStuckSources() {
        val now = Instant.now(clock)
        val stuckSources =
            eventSourceRepository
                .findStuckSources(now.minus(stalenessTimeout))
                .toList()
                .map { it to timeoutFor(it) }
                .filter { (source, timeout) -> source.lastImportAt?.isBefore(now.minus(timeout)) ?: true }

        for ((source, timeout) in stuckSources) {
            logger.warn {
                "Resetting stuck source '${source.slug}' from RUNNING to FAILED (last import: ${source.lastImportAt}, limit: ${timeout.toMinutes()} min)"
            }
            try {
                eventSourceRepository.save(
                    source.copy(
                        status = ImportStatus.FAILED.name,
                        lastError = "Import timed out (stuck in RUNNING for >${timeout.toMinutes()} minutes)",
                        // No exception to classify: a stuck row is a crash or a rollout, not a venue's answer (#708).
                        lastFailureReason = null,
                        retryCount = source.retryCount + 1
                    )
                )
            } catch (e: OptimisticLockingFailureException) {
                // Concurrently updated, so no longer stuck; the next tick re-evaluates.
                logger.info(e) { "Skipping stuck-source reset for '${source.slug}': version conflict indicates concurrent update" }
            }
        }
    }

    /** The larger of [stalenessTimeout] and the source's importer's [EventImporter.maxRunDuration]. */
    private fun timeoutFor(source: EventSourceEntity): Duration =
        maxRunDurationBySourceType[source.sourceType]?.let { maxOf(it, stalenessTimeout) } ?: stalenessTimeout

    companion object {
        /**
         * Longest a retrying source may wait. Six hours fits all three of a daily source's retries inside
         * the day it failed (+6 h, +12 h, +18 h). See [retryInterval].
         */
        private val MAX_RETRY_INTERVAL: Duration = Duration.ofHours(6)

        /**
         * Maximum exponent, so `2^retryCount` cannot overflow a [Duration] before the cap applies;
         * `maxRetries` is operator-configurable.
         */
        private const val MAX_BACKOFF_EXPONENT = 6

        /** Default staleness timeout: sources stuck in RUNNING for longer than this are reset to FAILED. */
        private val DEFAULT_STALENESS_TIMEOUT: Duration = Duration.ofMinutes(30)
    }
}
