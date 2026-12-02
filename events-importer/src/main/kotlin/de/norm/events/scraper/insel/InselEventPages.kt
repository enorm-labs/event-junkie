package de.norm.events.scraper.insel

import de.norm.events.scraper.parseOffsetToBerlin
import java.time.LocalDate

/**
 * Pure matcher from a listing entry to its event page, `/kultur/<dd-MM-yyyy>-<slug>`, by way of
 * `sitemap.xml`. The path is not built from the entry alone: a sold-out night keeps the path it was
 * published under, while its CMS slug gains the prefix (`sold-out-dead-phoenix-berlin` is at
 * `/kultur/05-12-2026-dead-phoenix-berlin`).
 */
internal object InselEventPages {
    /** Every event page [sitemap] lists, by the date in its path. */
    fun parse(sitemap: String): Map<LocalDate, List<String>> =
        EVENT_PAGE
            .findAll(sitemap)
            .mapNotNull { match ->
                val (day, month, year) = match.destructured
                val date = runCatching { LocalDate.of(year.toInt(), month.toInt(), day.toInt()) }.getOrNull() ?: return@mapNotNull null
                date to match.value
            }.groupBy({ it.first }, { it.second })

    /**
     * The page of [node] among [pages]: the one on its date whose path ends in its slug, or one ending
     * in a slug the entry's own ends with. A date with a single page takes that page. Null otherwise.
     */
    fun match(
        node: InselEventNode,
        pages: Map<LocalDate, List<String>>
    ): String? {
        val date = node.time.parseOffsetToBerlin()?.toLocalDate() ?: return null
        val candidates = pages[date].orEmpty()
        val slug =
            node.slug
                ?.trim()
                ?.lowercase()
                .orEmpty()
        val bySlug =
            candidates.filter { url ->
                val tail = url.substringAfterLast('/').drop(DATE_PREFIX_LENGTH).lowercase()
                slug.isNotEmpty() && (tail == slug || slug.endsWith("-$tail") || tail.endsWith("-$slug"))
            }
        return bySlug.singleOrNull() ?: candidates.singleOrNull()?.takeIf { bySlug.isEmpty() }
    }

    /** An event page in the sitemap, with its date's day, month and year captured. */
    private val EVENT_PAGE = Regex("""https?://[^\s<]+/kultur/(\d{2})-(\d{2})-(\d{4})-[^\s<]+""")

    /** `dd-MM-yyyy-`, the date in front of the slug. */
    private const val DATE_PREFIX_LENGTH = 11
}
