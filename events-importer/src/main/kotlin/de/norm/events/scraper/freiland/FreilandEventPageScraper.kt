package de.norm.events.scraper.freiland

import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.resolveUrl
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document

/**
 * Pure parser for one date's page, `/de/event/{eventId}/{slug}/{date}`. Its Inertia `props.page` repeats the
 * listing's row and adds the poster, which the listing lacks. One page serves every date of its series.
 */
class FreilandEventPageScraper {
    private val logger = KotlinLogging.logger {}

    /** What the page adds, its poster null when it shows none; null for a page without the payload. */
    fun scrape(document: Document): FreilandEventPage? {
        val page = inertiaProps(document, logger)?.path("page")?.takeIf { it.isObject } ?: return null
        val image =
            page
                .path("image")
                .firstOrNull()
                ?.path("url_part")
                ?.asString("")
                .blankToNull()
        return FreilandEventPage(image?.let { resolveUrl(document.location(), it) })
    }
}

/** What a freiLand event page adds to its dates. */
data class FreilandEventPage(
    val imageUrl: String?
)
