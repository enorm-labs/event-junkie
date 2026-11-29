package de.norm.events.image

import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.flow.toList
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.Instant
import java.util.Locale

/**
 * Turns each stored original into the files the site serves.
 *
 * **Runs at import time, never per request.** imgproxy's documented shape is a resizing proxy in
 * front of a CDN; ADR-012 rejected a CDN and §5 of both privacy notices says there is none, so
 * on-demand resizing would spend CPU per visitor and cache nothing. Generating once makes every
 * object immutable and content addressed, which is what earns the one-year cache header.
 *
 * **It also fills in what the JVM could not measure.** A stock JDK has no WebP or AVIF reader, so
 * [ImageFetcher] leaves `intrinsic_width` null for those — 16% of staging's corpus. imgproxy decodes
 * them, so the dimensions arrive here.
 */
@Service
@Suppress("LongParameterList") // Constructor injection: one parameter per collaborator; splitting the service hides the wiring.
class ImageDerivativeService(
    private val repository: CachedImageRepository,
    private val variantRepository: CachedImageVariantRepository,
    private val client: ImgproxyClient,
    private val storage: ImageStorage,
    private val properties: ImgproxyProperties,
    private val imageProperties: ImageProperties,
    private val metrics: ImageCacheMetrics,
    private val clock: Clock = Clock.systemUTC()
) {
    private val logger = KotlinLogging.logger {}

    /**
     * Generates the missing derivatives for one batch of originals.
     *
     * Nothing here fails an image outright. A width imgproxy refuses simply produces no row, and the
     * next pass asks again — which is what makes an interrupted run cost a retry rather than a gap.
     * The one exception is an original the bucket no longer holds: that row goes back to the cache
     * pass (#5707), because asking imgproxy again would get the same 404 forever.
     */
    suspend fun generateBatch(): DerivativeOutcome {
        if (!properties.enabled || !storage.isEnabled()) return DerivativeOutcome()

        val pending = repository.findNeedingDerivatives(properties.expectedVariants, imageProperties.batchSize).toList()
        if (pending.isEmpty()) return DerivativeOutcome()

        var outcome = DerivativeOutcome()
        pending.forEach { outcome = outcome + generateFor(it) }

        metrics.recordDerivativePass(outcome)
        logger.info { "Derivative pass: $outcome" }
        return outcome
    }

    // Guard clauses: an image with no hash or no id is not an error, it is simply not ready.
    private suspend fun generateFor(image: CachedImageEntity): DerivativeOutcome {
        val hash = image.contentHash ?: return DerivativeOutcome()
        val imageId = image.id ?: return DerivativeOutcome()
        val existing =
            variantRepository
                .findByCachedImageId(imageId)
                .toList()
                .map { it.width to it.format }
                .toSet()

        val source = SourceCheck(hash)
        val probe = if (existing.isEmpty()) probe(hash) else null
        if (probe?.spread != null && probe.isBlank) return reject(image, imageId, probe.spread)
        if (probe != null && source.isMissing(probe.result)) return refetch(image, imageId, hash)

        var written = 0
        var refused = 0
        properties.widths.forEach { width ->
            properties.formats.forEach { format ->
                if (width to format in existing) return@forEach

                val result = probe?.resultAt(width, format) ?: client.render(hash, width, format)
                if (source.isMissing(result)) return refetch(image, imageId, hash)
                if (store(imageId, hash, width, format, result)) written++ else refused++
            }
        }

        return DerivativeOutcome(images = 1, variants = written, refused = refused)
    }

    /** Stores one render and records its row. False when imgproxy refused it or the store failed. */
    private suspend fun store(
        imageId: Long,
        hash: String,
        width: Int,
        format: String,
        result: RenderResult
    ): Boolean {
        val bytes = (result as? RenderResult.Rendered)?.bytes ?: return false
        val key = storage.storeDerivative(hash, width, format, bytes) ?: return false
        variantRepository.save(
            CachedImageVariantEntity(
                cachedImageId = imageId,
                width = width,
                format = format,
                storageKey = key,
                byteSize = bytes.size.toLong()
            )
        )
        return true
    }

    /**
     * Renders the smallest JPEG before anything else, and measures it.
     *
     * JPEG because it is the one format the JVM decodes, and the one the site cannot serve without.
     * Null when JPEG is not configured. A refusal, or bytes that do not decode, leave the spread
     * null: each of those keeps the image.
     */
    private suspend fun probe(hash: String): Probe? {
        if (JPEG !in properties.formats) return null
        val width = properties.widths.minOrNull() ?: return null
        val result = client.render(hash, width, JPEG)
        val spread = (result as? RenderResult.Rendered)?.let { DerivativeUniformity.luminanceSpread(it.bytes) }
        return Probe(width, JPEG, result, spread)
    }

    /**
     * Asks the bucket, once per image, whether a 404 from imgproxy means the original is gone.
     *
     * Once, because the first 404 answers for every width. Only a 404, because every other refusal is
     * about the bytes, not about where they are.
     */
    private inner class SourceCheck(
        private val hash: String
    ) {
        private var asked = false

        suspend fun isMissing(result: RenderResult): Boolean {
            if (asked || result !is RenderResult.Refused || !result.isNotFound) return false
            asked = true
            return storage.originalExists(hash) == false
        }
    }

    /**
     * Sends an image whose original is gone back to the cache pass, which downloads it again.
     *
     * The row loses its hash, so this pass stops asking imgproxy for it. It loses its validators, so
     * the venue answers 200 rather than 304. `last_seen_at` at the epoch puts it first in the next
     * refresh batch. Its variant rows go too: the sweep that loses an original deletes the hash's
     * derivatives with it, and the cache pass only drops variants for a hash it can compare.
     * Not `failed_at`: the venue's URL works, and the fault is our bucket's.
     */
    private suspend fun refetch(
        image: CachedImageEntity,
        imageId: Long,
        hash: String
    ): DerivativeOutcome {
        logger.warn { "Original $hash of image $imageId is missing from the bucket; the next cache pass fetches it again" }
        repository.deleteVariants(imageId)
        repository.save(
            image.copy(
                contentHash = null,
                etag = null,
                lastModified = null,
                lastSeenAt = Instant.EPOCH,
                updatedAt = clock.instant()
            )
        )
        return DerivativeOutcome(images = 1, missing = 1)
    }

    /**
     * Writes no variant, and marks the row so the next pass does not render it again.
     *
     * `failure_reason` without `failed_at` is the mark. A fetch that brings new bytes clears both,
     * so a venue that replaces the flyer gets a new measurement.
     */
    private suspend fun reject(
        image: CachedImageEntity,
        imageId: Long,
        spread: Double
    ): DerivativeOutcome {
        val measured = "%.2f".format(Locale.ROOT, spread)
        logger.info { "Blank derivative rejected for image $imageId: luminance spread $measured < ${DerivativeUniformity.BLANK_SPREAD}" }
        repository.save(image.copy(failureReason = "$BLANK_REASON_PREFIX $measured", updatedAt = clock.instant()))
        return DerivativeOutcome(images = 1, blank = 1)
    }

    private class Probe(
        val width: Int,
        val format: String,
        val result: RenderResult,
        val spread: Double?
    ) {
        val isBlank: Boolean get() = spread != null && spread < DerivativeUniformity.BLANK_SPREAD

        /** The probe's answer when it was rendered at [width] in [format], so it is not asked twice. */
        fun resultAt(
            width: Int,
            format: String
        ): RenderResult? = result.takeIf { width == this.width && format == this.format }
    }

    private companion object {
        const val JPEG = "jpg"
        const val BLANK_REASON_PREFIX = "blank derivative: luminance spread"
    }
}

/** What one derivative pass did. */
data class DerivativeOutcome(
    val images: Int = 0,
    val variants: Int = 0,
    val refused: Int = 0,
    /** Images whose JPEG probe was blank, so no variant was written for them. */
    val blank: Int = 0,
    /** Images whose original was not in the bucket, sent back to the cache pass to download again. */
    val missing: Int = 0
) {
    operator fun plus(other: DerivativeOutcome): DerivativeOutcome =
        DerivativeOutcome(
            images + other.images,
            variants + other.variants,
            refused + other.refused,
            blank + other.blank,
            missing + other.missing
        )

    override fun toString(): String = "$images image(s), $variants variant(s) written, $refused refused, $blank blank, $missing missing"
}
