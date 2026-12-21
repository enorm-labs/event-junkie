package de.norm.events.scraper.friedrichstadtpalast

import de.norm.events.event.EventType
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.attrAt
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.descriptionText
import de.norm.events.scraper.ogImageUrl
import de.norm.events.scraper.parseIsoDate
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document

/**
 * Pure parser for one Grand Show's page, `/show/<slug>/`. The show is one run, from the first day its
 * calendar still lists to the last. A day is `data-events-day="2026-12-22"`. The ticket buttons'
 * `data-timestamp` is never read: it holds the day of the request, not of the performance.
 */
class FriedrichstadtPalastShowPageScraper {
    private val logger = KotlinLogging.logger {}

    /** The links the house's menu labels `… Grand Show`; a `… Young Show` is not one. */
    fun showUrls(document: Document): List<String> =
        document
            .select("a[href*=/show/]")
            .filter { it.text().endsWith(GRAND_SHOW_LABEL) }
            .map { it.absUrl("href") }
            .distinctBy(::slug)

    fun scrape(
        document: Document,
        url: String
    ): ScrapedEvent? {
        // Not the h1, which the page of a show still to open leaves empty.
        val title = document.attrAt("meta[property=og:title]", "content")?.replace(HOUSE_SUFFIX, "").blankToNull()
        val days = document.select("[data-events-day]").mapNotNull { parseIsoDate(it.attr("data-events-day")) }
        if (title == null || days.isEmpty()) {
            logger.warn { "Friedrichstadt-Palast show page $url has no title or no performance day, skipping" }
            return null
        }
        val first = days.min()
        return ScrapedEvent(
            title = title,
            description = document.selectFirst("section.content-center .text")?.descriptionText(),
            eventType = EventType.SHOW.name,
            eventDate = first,
            endDate = days.max().takeIf { it > first },
            imageUrl = document.ogImageUrl(),
            sourceUrl = url,
            sourceId = "${EventSource.FRIEDRICHSTADTPALAST.sourceIdPrefix}show-${slug(url)}"
        )
    }

    private fun slug(url: String): String = url.trimEnd('/').substringAfterLast('/')

    private companion object {
        const val GRAND_SHOW_LABEL = "Grand Show"

        /** `BLINDED by DELIGHT - Friedrichstadt-Palast Berlin`. */
        val HOUSE_SUFFIX = Regex("""\s+[-–]\s+Friedrichstadt-Palast.*$""")
    }
}
