package de.norm.events.image

import de.norm.events.common.runScheduled
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Service

/**
 * Runs the image cache pass on its own tick.
 *
 * **Separate from the import pipeline deliberately.** Fetching an image inside the transaction that
 * writes events would hold that transaction open across the network, and it would tie a venue's
 * image being slow to its events failing to import. The two also want different cadences: events
 * change daily, an image at a URL almost never does.
 *
 * The pass is a no-op while `app.images.fetch-enabled` is false, which is the default.
 *
 * Both ticks hold [ImageWorkLock], so a sweep never deletes the object of a hash a cache pass is writing.
 * An in-process lock is enough because `importer.replicaCount` is pinned to 1.
 */
@Service
class ScheduledImageCacheService(
    private val imageCacheService: ImageCacheService,
    private val derivativeService: ImageDerivativeService,
    private val removalService: ImageRemovalService,
    private val lock: ImageWorkLock
) {
    private val logger = KotlinLogging.logger {}

    @Scheduled(fixedDelayString = "\${app.images.tick-millis:300000}")
    suspend fun tick() =
        runScheduled(logger, "Image cache pass failed") {
            lock.withLock {
                // Fetch first, then derive. A derivative needs an original, so deriving first would
                // simply find nothing on the pass that fetched it.
                imageCacheService.refreshBatch()
                derivativeService.generateBatch()
            }
        }

    /**
     * The orphan sweep, on a much slower tick than the fetch.
     *
     * Six hours because it lists the whole bucket, and because nothing it deletes is urgent — the
     * takedown route is what answers a venue now. Running it every five minutes would spend a
     * listing to find nothing, most times.
     *
     * [ImageRemovalService.sweep] takes [ImageWorkLock] itself, so this tick and the admin route wait for a running cache pass alike.
     */
    @Scheduled(fixedDelayString = "\${app.images.sweep.tick-millis:21600000}")
    suspend fun sweepTick() = runScheduled(logger, "Image sweep failed") { removalService.sweep() }
}
