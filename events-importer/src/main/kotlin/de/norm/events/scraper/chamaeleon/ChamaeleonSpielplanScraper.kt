package de.norm.events.scraper.chamaeleon

import de.norm.events.event.EventType
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.attrAt
import de.norm.events.scraper.collapseShowRuns
import de.norm.events.scraper.lastPathSegment
import de.norm.events.scraper.parseIsoDate
import de.norm.events.scraper.parseListing
import de.norm.events.scraper.parsePriceValue
import de.norm.events.scraper.parseTime
import de.norm.events.scraper.textAt
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

/**
 * Pure HTML parser for the Chamäleon's Spielplan (`/de/spielplan/`). An `article.Schedule__show` is
 * one performance: `time[datetime]` for the day and the start, the show's page, the company as the
 * subtitle, the lowest price, a shop link, and `--unavailable` once sold out.
 *
 * A show plays for months, so each is one run ([collapseShowRuns]) keyed on its page. A one-off
 * performance, as on New Year's Eve, stays a row with its time.
 */
class ChamaeleonSpielplanScraper {
    private val logger = KotlinLogging.logger {}

    fun scrape(
        document: Document,
        baseUrl: String
    ): List<ScrapedEvent> =
        document
            .select("article.Schedule__show")
            .parseListing(logger, "Chamäleon performance", url = baseUrl, parse = ::parseShow)
            .collapseShowRuns { event -> event.sourceId.substringBefore("-${event.eventDate}") }

    private fun parseShow(show: Element): ScrapedEvent? {
        val title = show.textAt(".Schedule__titleLink")
        val page = show.selectFirst("a.Schedule__titleLink[href]")?.absUrl("href")?.takeIf { it.isNotBlank() }
        val start = show.attrAt("time.Schedule__time[datetime]", "datetime")
        // A second performance on one day leaves the date cell empty, so the start's own date comes first.
        val date = (start ?: show.attrAt(".Schedule__date time[datetime]", "datetime"))?.let(::parseIsoDate)
        if (title == null || page == null || date == null) {
            logger.warn { "Chamäleon performance without a title, a page or a date ($title, $page, $date), skipping it" }
            return null
        }
        val time = start?.substringAfter("T", "")?.take(CLOCK_LENGTH)?.let(::parseTime)
        return ScrapedEvent(
            title = title,
            subtitle = show.textAt(".Schedule__informationLine--primary")?.removePrefix("by "),
            eventType = EventType.SHOW.name,
            eventDate = date,
            startTime = time,
            sourceUrl = page,
            sourceId = "${EventSource.CHAMAELEON.sourceIdPrefix}${lastPathSegment(page)}-$date-${time?.toString()?.replace(":", "") ?: "day"}",
            ticketUrl = show.attrAt("a.Schedule__ticketButton[href]", "href"),
            pricePresale = parsePriceValue(show.textAt(".Schedule__price")),
            soldOut = show.hasClass("Schedule__show--unavailable")
        )
    }

    private companion object {
        /** `20:00` of `2026-12-22T20:00:00+01:00`: the offset defeats `parseIsoTime`. */
        const val CLOCK_LENGTH = 5
    }
}
