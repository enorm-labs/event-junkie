package de.norm.events.scraper.blokantine

import de.norm.events.common.BERLIN
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.dateOrNull
import de.norm.events.scraper.imgSrcAt
import de.norm.events.scraper.parseListing
import de.norm.events.scraper.textAt
import de.norm.events.scraper.withoutThumbnailSize
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.net.URI
import java.time.Clock
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/**
 * Reads the B.L.O. Ateliers listing: one `.grid-item-event` per event with the title, the date as `19/12/2026`, a second
 * date after `bis` for a run, and the poster. The list is an archive, newest first, so a past row is dropped here,
 * before its page is read.
 *
 * The listing mixes the Kantine's nights with the yoga classes and workshops of the whole site, and only the event page
 * tells them apart. So every row is [ScrapedEvent.venueUnconfirmed] until its page has loaded.
 */
class BloKantineOverviewPageScraper(
    private val clock: Clock = Clock.system(BERLIN)
) {
    private val logger = KotlinLogging.logger {}

    fun scrape(
        document: Document,
        baseUrl: String
    ): List<ScrapedEvent> {
        val today = LocalDate.now(clock)
        return document
            .select(".grid-item-event")
            .parseListing(logger, "a B.L.O. Kantine event item", url = baseUrl, parse = ::parseItem)
            .filterNot { (it.endDate ?: it.eventDate).isBefore(today) }
    }

    private fun parseItem(item: Element): ScrapedEvent? {
        val url = item.selectFirst("a.event-link[href]")?.absUrl("href").orEmpty()
        val title = item.textAt(".event-name")
        val dates = item.select(".metadata-date").map { it.text() }
        val date = dates.firstOrNull()?.let(::parseListingDate)
        if (url.isBlank() || title == null || date == null) {
            logger.warn { "B.L.O. Kantine event '$title' at '$url' has no title, link or readable date '${dates.firstOrNull()}', skipping" }
            return null
        }
        return ScrapedEvent(
            title = title,
            eventDate = date,
            endDate = dates.getOrNull(1)?.let(::parseListingDate)?.takeIf { it.isAfter(date) },
            imageUrl = item.imgSrcAt(".event-image img")?.withoutThumbnailSize(),
            sourceUrl = url,
            sourceId = bloKantineSourceId(url),
            venueUnconfirmed = true
        )
    }

    private companion object {
        val LISTING_DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("dd/MM/yyyy")

        fun parseListingDate(text: String): LocalDate? = dateOrNull { LocalDate.parse(text.trim(), LISTING_DATE) }
    }
}

/** The post's slug, the same on the listing and on the event page. */
internal fun bloKantineSourceId(url: String): String = "${EventSource.BLO_KANTINE.sourceIdPrefix}${URI(url).path.trim('/')}"
