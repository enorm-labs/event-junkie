package de.norm.events.image

import de.norm.events.LogContextConfiguration
import io.github.oshai.kotlinlogging.KotlinLogging
import io.github.oshai.kotlinlogging.Level
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.future.await
import org.springframework.stereotype.Component
import software.amazon.awssdk.core.async.AsyncResponseTransformer
import software.amazon.awssdk.http.HttpStatusCode
import software.amazon.awssdk.services.s3.S3AsyncClient
import software.amazon.awssdk.services.s3.model.GetObjectRequest
import software.amazon.awssdk.services.s3.model.NoSuchKeyException
import software.amazon.awssdk.services.s3.model.S3Exception

/**
 * Reads one derivative out of the bucket. Whole bytes rather than a streamed body, safe because a
 * derivative is imgproxy output at one of five widths, tens of kilobytes: `Content-Length` stays
 * exact and a transport fault surfaces before a byte of a 200 has been written. Only
 * derivatives are read: the key comes from a `cached_image_variant` row and nothing here can
 * name `originals/`, which keeps an original's EXIF off the wire (ADR-020 §"What this
 * obliges"). Behind [ImageObjectCache], since Object Storage is Ceph on hard disks (#847).
 */
@Component
class ImageObjectReader(
    private val client: S3AsyncClient?,
    private val properties: ImageServingProperties,
    private val cache: ImageObjectCache
) {
    private val logger = KotlinLogging.logger {}

    /**
     * Returns [storageKey] in the three outcomes a caller answers differently, through
     * [ImageObjectCache].
     */
    suspend fun read(storageKey: String): ImageObject = cache.get(storageKey, ::fetch)

    private suspend fun fetch(storageKey: String): ImageObject {
        val s3 = client ?: return ImageObject.Unavailable

        return try {
            ImageObject.Found(retryingRefusalOnce(s3, storageKey))
        } catch (e: CancellationException) {
            // The visitor went away mid-read, which is no fault of the store. Caught below it became
            // an `unavailable` outcome and a false ej-image-store-unreachable (#1807).
            throw e
        } catch (e: NoSuchKeyException) {
            // A row promised an object that is not there: a warning, the shape of a sweep that deleted
            // something it should have kept.
            logger.at(Level.WARN) {
                message = "Variant row points at missing object"
                cause = e
                payload = mapOf(LogContextConfiguration.STORAGE_KEY to storageKey)
            }
            ImageObject.Missing
        } catch (
            // The SDK wraps transport, signature and permission faults in unrelated types; all of them
            // mean the store is unavailable, never an absence a browser may cache.
            @Suppress("TooGenericExceptionCaught")
            e: Exception
        ) {
            logger.at(Level.WARN) {
                message = "Could not read the object"
                cause = e
                payload = mapOf(LogContextConfiguration.STORAGE_KEY to storageKey)
            }
            ImageObject.Unavailable
        }
    }

    /**
     * [get], and once more after a 403. The bucket has no policy, so a 403 is the store briefly
     * refusing a signed request, and the SDK does not retry it (#6174). Any other failure, a
     * `NoSuchKey` among them, is thrown as it came.
     */
    private suspend fun retryingRefusalOnce(
        s3: S3AsyncClient,
        storageKey: String
    ): ByteArray =
        try {
            get(s3, storageKey)
        } catch (e: S3Exception) {
            if (e.statusCode() != HttpStatusCode.FORBIDDEN) throw e
            logger.at(Level.WARN) {
                message = "Object store refused the read, retrying once"
                cause = e
                payload = mapOf(LogContextConfiguration.STORAGE_KEY to storageKey)
            }
            get(s3, storageKey)
        }

    private suspend fun get(
        s3: S3AsyncClient,
        storageKey: String
    ): ByteArray =
        s3
            .getObject(
                GetObjectRequest
                    .builder()
                    .bucket(properties.storage.bucket)
                    .key(storageKey)
                    .build(),
                AsyncResponseTransformer.toBytes()
            ).await()
            .asByteArray()
}

/**
 * What came back. [Missing] and [Unavailable] both mean no bytes, and conflating them would be a
 * caching bug: a 404 a browser may remember against a 503 it must not.
 */
sealed interface ImageObject {
    /** Not a data class: generated equality on an array compares identity, and nothing compares these. */
    class Found(
        val bytes: ByteArray
    ) : ImageObject

    data object Missing : ImageObject

    data object Unavailable : ImageObject
}
