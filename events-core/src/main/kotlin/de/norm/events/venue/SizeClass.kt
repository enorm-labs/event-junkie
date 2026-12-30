package de.norm.events.venue

import com.fasterxml.jackson.annotation.JsonValue

/**
 * How big a venue is, for the venues that publish no capacity (#7785). The [slug] is what `venue.size_class` and the
 * API carry. V406's check constraint holds the same thresholds.
 */
enum class SizeClass(
    @get:JsonValue val slug: String
) {
    SMALL("small"),
    MEDIUM("medium"),
    LARGE("large");

    companion object {
        /** The largest capacity that is still [SMALL]. */
        const val SMALL_MAX = 250

        /** The smallest capacity that is [LARGE]. */
        const val LARGE_MIN = 1000

        fun fromSlug(slug: String?): SizeClass? = entries.firstOrNull { it.slug == slug }

        fun fromCapacity(capacity: Int): SizeClass =
            when {
                capacity <= SMALL_MAX -> SMALL
                capacity < LARGE_MIN -> MEDIUM
                else -> LARGE
            }

        /** A published capacity decides the class; without one, the curated [stored] class counts. */
        fun effective(
            capacity: Int?,
            stored: String?
        ): SizeClass? = capacity?.let(::fromCapacity) ?: fromSlug(stored)
    }
}
