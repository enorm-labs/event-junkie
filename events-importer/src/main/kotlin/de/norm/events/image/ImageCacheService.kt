package de.norm.events.image

import de.norm.events.scraper.encodeForUri
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.flow.toList
import org.springframework.stereotype.Service
import java.net.URI
import java.time.Clock
import java.time.Instant

/**
 * Keeps `cached_image` in step with the image URLs the importer has seen.
 *
 * **It records what an image is. It stores no bytes** — the storage client arrives in PR 4, and the
 * content hash computed here is what makes two events sharing a poster converge on one object then.
 *
 * Every outcome writes a row, including a refusal. A URL with no row is one nobody has tried; a URL
 * with `failed_at` is one that has been tried and did not work, and the difference is what stops a
 * dead link being requested every night (ADR-019 §3.6).
 */
@Service
class ImageCacheService(
    private val repository: CachedImageRepository,
    private val fetcher: ImageFetcher,
    private val storage: ImageStorage,
    private val properties: ImageProperties,
    private val metrics: ImageCacheMetrics,
    private val clock: Clock = Clock.systemUTC()
) {
    private val logger = KotlinLogging.logger {}

    /**
     * Fetches one batch: URLs never tried, then rows old enough to re-check.
     *
     * New URLs come first because an event with no image looks broken, while a stale copy of one
     * still shows something.
     *
     * @return what happened, for the log and for the tests.
     */
    suspend fun refreshBatch(): CacheOutcome {
        if (!properties.fetchEnabled) {
            logger.debug { "Image fetching is disabled; nothing to do" }
            return CacheOutcome()
        }

        val now = clock.instant()
        val fresh = repository.findUncachedImageUrls(properties.batchSize).toList()
        val stale =
            if (fresh.size >= properties.batchSize) {
                emptyList()
            } else {
                repository
                    .findDueForRefresh(
                        refreshBefore = now.minus(properties.refreshAfter),
                        retryBefore = now.minus(properties.retryFailedAfter),
                        throttledBefore = now.minus(properties.retryThrottledAfter),
                        limit = properties.batchSize - fresh.size
                    ).toList()
            }

        // A host that answered 429 is asked nothing more this pass. A skipped URL gets no row, so the next pass offers it again.
        val skippedByHost = mutableMapOf<String, Int>()
        var outcome = CacheOutcome()
        (fresh.map { null to it } + stale.map { it to it.sourceUrl }).forEach { (existing, url) ->
            val host = hostOf(url)
            val skipped = skippedByHost[host]
            outcome +=
                if (skipped != null) {
                    skippedByHost[host] = skipped + 1
                    CacheOutcome(skipped = 1)
                } else {
                    record(existing = existing, url = url, now = now, onThrottled = { skippedByHost[host] = 0 })
                }
        }

        skippedByHost.forEach { (host, skipped) -> logger.warn { "Image host $host answered 429; skipped $skipped more of its images this pass" } }
        metrics.recordFetchPass(outcome)
        if (outcome.total > 0) logger.info { "Image cache pass: $outcome" }
        return outcome
    }

    private suspend fun record(
        existing: CachedImageEntity?,
        url: String,
        now: Instant,
        onThrottled: () -> Unit
    ): CacheOutcome {
        val base = existing ?: CachedImageEntity(sourceUrl = url)

        return when (val result = fetcher.fetch(url, etag = existing?.etag, lastModified = existing?.lastModified)) {
            is ImageFetchResult.NotModified -> {
                // The host confirmed the stored bytes, so a retried failure is a success again. Left
                // set, `failed_at` kept the row in the retry branch and due on every pass (#2962).
                repository.save(base.copy(failedAt = null, failureReason = null, failureKind = null, lastSeenAt = now, updatedAt = now))
                CacheOutcome(unchanged = 1)
            }

            is ImageFetchResult.Rejected -> {
                // One line per refusal, bounded by the batch. The host says whose image it is; the
                // path adds nothing an operator acts on, and the row holds the full URL.
                logger.warn { "Image refused by ${hostOf(url)}: ${result.reason}" }
                if (result.kind == ImageFailureKind.THROTTLED) onThrottled()
                // The reason is stored so an operator can see *why* an image is missing. Without it
                // a blank card is indistinguishable from a venue that published no image at all.
                repository.save(
                    base.copy(failedAt = now, failureReason = result.reason, failureKind = result.kind, lastSeenAt = now, updatedAt = now)
                )
                CacheOutcome(failed = 1)
            }

            is ImageFetchResult.Success -> {
                // Store first, record second. The other order would leave a row claiming an object
                // that does not exist, and the serving path reads the row rather than the bucket.
                val stored = storage.storeOriginal(result.contentHash, result.contentType, result.bytes)

                // **A storage failure is not a bad URL, and must not be cached as one.** The venue
                // answered correctly; our bucket did not take the bytes. Writing a row here would
                // hide the URL behind a refresh window, so a transient outage would cost every image
                // a month. Leaving no row means the next pass finds it again immediately.
                if (storage.isEnabled() && stored == null) return CacheOutcome(failed = 1)

                // Variant keys carry the hash. Kept under new bytes, they serve the old image until the sweep
                // deletes the old hash's objects, then 404. Dropping them makes the derivative pass rebuild.
                val rehashed = existing?.contentHash != null && existing.contentHash != result.contentHash
                if (rehashed) existing.id?.let { repository.deleteVariants(it) }

                repository.save(
                    base.copy(
                        contentHash = result.contentHash,
                        contentType = result.contentType,
                        byteSize = result.byteSize,
                        intrinsicWidth = result.width,
                        intrinsicHeight = result.height,
                        etag = result.etag,
                        lastModified = result.lastModified,
                        fetchedAt = now,
                        lastSeenAt = now,
                        // Clearing these is what lets a URL recover. A venue that fixes a broken
                        // image would otherwise stay in the negative cache until somebody noticed.
                        failedAt = null,
                        failureReason = null,
                        failureKind = null,
                        updatedAt = now
                    )
                )
                CacheOutcome(fetched = 1)
            }
        }
    }
}

private fun hostOf(url: String): String = runCatching { URI(url.encodeForUri()).host }.getOrNull() ?: "an unparseable URL"

/** What one pass did, split the way `UpsertOutcome` splits an import. A skipped URL was not asked, so it is outside [total] and the metric. */
data class CacheOutcome(
    val fetched: Int = 0,
    val unchanged: Int = 0,
    val failed: Int = 0,
    val skipped: Int = 0
) {
    val total: Int get() = fetched + unchanged + failed

    operator fun plus(other: CacheOutcome): CacheOutcome =
        CacheOutcome(fetched + other.fetched, unchanged + other.unchanged, failed + other.failed, skipped + other.skipped)

    override fun toString(): String = "$fetched fetched, $unchanged unchanged, $failed failed" + if (skipped > 0) ", $skipped skipped" else ""
}
