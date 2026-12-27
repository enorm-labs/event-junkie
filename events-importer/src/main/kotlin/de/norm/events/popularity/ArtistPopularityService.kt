package de.norm.events.popularity

import de.norm.events.common.BERLIN
import de.norm.events.common.rethrowIfCancelled
import de.norm.events.popularity.ArtistPopularityMetrics.Companion.FAILED
import de.norm.events.popularity.ArtistPopularityMetrics.Companion.READ
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.sync.Mutex
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.Instant
import java.time.LocalDate

/** What one pass read, for its closing log line and the tests. */
data class PopularitySummary(
    val artists: Int,
    val read: Int,
    val failed: Int
)

/**
 * One pass over the acts billed in the next [PopularityProperties.horizonDays] days (#7491): ListenBrainz listener
 * counts by MusicBrainz id, in batches. A failed batch costs only its own artists, which keep their last counts.
 *
 * Deezer's fan count was left out: its API terms forbid a local copy of its metadata (§III.4).
 */
@Service
class ArtistPopularityService(
    private val store: ArtistPopularityStore,
    private val listenBrainz: ListenBrainzClient,
    private val properties: PopularityProperties,
    private val metrics: ArtistPopularityMetrics,
    private val clock: Clock = Clock.system(BERLIN)
) {
    private val logger = KotlinLogging.logger {}

    /** Held while a pass runs, so the schedule and the admin trigger never run two at once. */
    private val running = Mutex()

    /** Runs one pass, or returns `null` when reading is off, a pass is already running, or this one failed. */
    @Suppress("TooGenericExceptionCaught", "SuspendFunSwallowedCancellation") // A pass that fails is logged here; the callers only start it.
    suspend fun runOnce(): PopularitySummary? {
        if (!properties.enabled) {
            logger.info { "Artist popularity pass skipped: app.popularity.enabled is false" }
            return null
        }
        if (!running.tryLock()) {
            logger.info { "Artist popularity pass skipped: a pass is already running" }
            return null
        }
        return try {
            pass()
        } catch (e: Exception) {
            rethrowIfCancelled()
            logger.error(e) { "Artist popularity pass failed; the stored counts stay" }
            null
        } finally {
            running.unlock()
        }
    }

    @Suppress("TooGenericExceptionCaught", "SuspendFunSwallowedCancellation") // One failed batch is logged and counted; the next one runs.
    private suspend fun pass(): PopularitySummary {
        val today = LocalDate.now(clock)
        val targets = store.targets(today, today.plusDays(properties.horizonDays))
        logger.info { "Artist popularity pass started: ${targets.size} artist(s) billed from $today for ${properties.horizonDays} days" }
        val byMbid = targets.groupBy({ it.musicbrainzId }, { it.artistId })
        var read = 0
        var failed = 0
        byMbid.keys.chunked(PopularityProperties.LISTENBRAINZ_BATCH).forEach { batch ->
            val artists = batch.sumOf { byMbid.getValue(it).size }
            try {
                val counts = listenBrainz.listeners(batch)
                val writes = batch.flatMap { mbid -> byMbid.getValue(mbid).map { id -> id to counts[mbid] } }.toMap()
                store.storeListeners(writes, Instant.now(clock))
                read += artists
            } catch (e: Exception) {
                rethrowIfCancelled()
                logger.warn(e) { "ListenBrainz batch of ${batch.size} id(s) failed; those artists keep their last count" }
                failed += artists
            }
        }
        metrics.record(READ, read)
        metrics.record(FAILED, failed)
        logger.info { "Artist popularity pass finished: $read read, $failed failed, of ${targets.size} artist(s)" }
        return PopularitySummary(targets.size, read, failed)
    }
}
