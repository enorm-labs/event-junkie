package de.norm.events.scraper.lindenpark

import de.norm.events.scraper.EventSource
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.cleanEventTitle
import de.norm.events.scraper.extractEventSlug
import de.norm.events.scraper.inferConcertVenueType
import de.norm.events.scraper.parseListing
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.time.LocalDate
import java.time.YearMonth

/**
 * Pure parser for the Modern Events Calendar list on `/veranstaltungen/`. Each row prints the day of the
 * month, the title, the room and a ticket link; the year and month are only in the row's month-divider
 * class (`mec-toggle-202612-8232`). The clock, the prices and the categories are on the event's own page
 * ([LindenparkEventPageScraper]), so the type here is a fallback from the title.
 */
class LindenparkListingPageScraper {
    private val logger = KotlinLogging.logger {}

    fun scrape(
        document: Document,
        baseUrl: String
    ): List<ScrapedEvent> =
        document
            .select(ROW)
            .parseListing(logger, "Lindenpark row", url = baseUrl) { toScrapedEvent(it) }
            .distinctBy { it.sourceId }

    private fun toScrapedEvent(row: Element): ScrapedEvent? {
        val link = row.selectFirst(TITLE_LINK) ?: return null
        val url = link.absUrl("href").takeIf { it.startsWith("http") } ?: return null
        val cleaned = cleanEventTitle(link.text())
        val title = cleaned.text.blankToNull() ?: return null
        val eventType = inferConcertVenueType(title, null)
        return ScrapedEvent(
            title = title,
            eventType = eventType,
            typeIsFallback = true,
            eventDate = dateOf(row) ?: return null,
            room = roomOf(row),
            sourceUrl = url,
            sourceId = "${EventSource.LINDENPARK.sourceIdPrefix}${extractEventSlug(url)}",
            ticketUrl = row.selectFirst(TICKET_LINK)?.absUrl("href")?.takeIf { it.startsWith("http") },
            soldOut = cleaned.soldOut
        )
    }

    private fun dateOf(row: Element): LocalDate? {
        val month = row.classNames().firstNotNullOfOrNull { MONTH_CLASS.matchEntire(it) } ?: return null
        val day =
            row
                .selectFirst(DAY)
                ?.text()
                ?.trimEnd('.')
                ?.toIntOrNull() ?: return null
        val (year, monthOfYear) = month.destructured
        return runCatching { YearMonth.of(year.toInt(), monthOfYear.toInt()).atDay(day) }.getOrNull()
    }

    /** The room before the house name: `Saal | Lindenpark Potsdam | …` is the Saal, a row without one has none. */
    private fun roomOf(row: Element): String? =
        row
            .selectFirst(PLACE)
            ?.text()
            ?.substringBefore(" | ")
            ?.trim()
            ?.takeUnless { HOUSE.containsMatchIn(it) }
            .blankToNull()

    private companion object {
        const val ROW = ".mec-skin-list-events-container article.mec-event-article"
        const val TITLE_LINK = ".mec-event-title a[href]"
        const val TICKET_LINK = ".tickets-in-slider a[href]"
        const val DAY = ".mec-event-date .event-d"
        const val PLACE = ".mec-event-loc-place"

        val MONTH_CLASS = Regex("""mec-toggle-(\d{4})(\d{2})-\d+""")
        val HOUSE = Regex("""^Lindenpark\b|Stahnsdorfer""", RegexOption.IGNORE_CASE)
    }
}
