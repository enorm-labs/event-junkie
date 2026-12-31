package de.norm.events.image

/**
 * The closed set of causes an image URL is refused for, beside the free text in `failure_reason`.
 *
 * The name is stored in `cached_image.failure_kind`, whose `CHECK` lists the same values, and [tag] is the
 * `reason` of `images.urls`. The free text holds a size or an exception class, so it can never be a tag.
 */
enum class ImageFailureKind {
    /** Over the byte limit or the pixel limit. */
    TOO_LARGE,

    /** Any answer that is not a 2xx, except a 429. */
    HTTP_ERROR,

    /** The host answered 429. The URL is not broken, so its cooldown is shorter. */
    THROTTLED,

    /** The host answered, and the bytes are no image we may store. */
    NOT_AN_IMAGE,

    /** The host's `robots.txt` forbids the URL, or could not be read. */
    ROBOTS,

    /** Our own guard refused the URL or a redirect target, so nothing was sent to it. */
    URL_REFUSED,

    /** The host does not resolve, or the transport failed. */
    FETCH_FAILED;

    val tag: String = name.lowercase()
}
