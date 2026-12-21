package de.norm.events.scraper.bluemaxtheater

import de.norm.events.event.EventType
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.attrAt
import de.norm.events.scraper.cleanEventTitle
import de.norm.events.scraper.imgSrcAt
import de.norm.events.scraper.parseListing
import de.norm.events.scraper.resolveUrl
import de.norm.events.scraper.textAt
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.time.LocalDate
import java.time.MonthDay

/**
 * Pure parser for the BlueMax Theater's page on ShowSlot, the producer that runs the house. One card is one run:
 * `13.11. - 30.12.2026,` above `BlueMax Theater Berlin`. Only the last day carries a year. ShowSlot tours its shows through
 * other cities, so a card that names another stage is left out.
 */
class BlueMaxTheaterOverviewPageScraper {
    private val logger = KotlinLogging.logger {}

    fun scrape(
        document: Document,
        baseUrl: String
    ): List<ScrapedEvent> =
        document
            .select("li[data-item=item-grid-media-text]")
            .filter { STAGE in it.text() }
            .parseListing(logger, "a BlueMax Theater run", url = baseUrl) { run(it, baseUrl) }

    private fun run(
        card: Element,
        baseUrl: String
    ): ScrapedEvent? {
        val title = card.textAt("h3")?.let(::cleanEventTitle)?.text
        val href = card.attrAt("a[href*=/musicals-shows/]", "href")
        val days = daysOf(card)
        if (title.isNullOrBlank() || href == null || days == null) {
            logger.warn { "BlueMax Theater card without a title, a page or its days, skipping: ${card.text()}" }
            return null
        }
        val (first, last) = days
        val slug = href.trimEnd('/').substringAfterLast('/')
        return ScrapedEvent(
            title = title,
            description =
                card
                    .select("p")
                    .firstOrNull { it.selectFirst(".lead") == null }
                    ?.text()
                    ?.ifBlank { null },
            eventType = EventType.SHOW.name,
            eventDate = first,
            endDate = last,
            imageUrl = card.imgSrcAt("picture img"),
            sourceUrl = resolveUrl(baseUrl, href),
            // The year, because a show that returns for another season keeps its page.
            sourceId = "${EventSource.BLUEMAX_THEATER.sourceIdPrefix}$slug-${first.year}"
        )
    }

    /** The run's first and last day, the first in the year before when the run spans New Year. */
    private fun daysOf(card: Element): Pair<LocalDate, LocalDate>? {
        val (startDay, startMonth, endDay, endMonth, year) = RUN.find(card.text())?.destructured ?: return null
        val start = MonthDay.of(startMonth.toInt(), startDay.toInt())
        val end = MonthDay.of(endMonth.toInt(), endDay.toInt())
        val endYear = year.toInt()
        return start.atYear(if (start > end) endYear - 1 else endYear) to end.atYear(endYear)
    }

    private companion object {
        const val STAGE = "BlueMax Theater"
        val RUN = Regex("""(\d{1,2})\.(\d{1,2})\.\s*[-–]\s*(\d{1,2})\.(\d{1,2})\.(\d{4})""")
    }
}
