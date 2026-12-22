package de.norm.events.scraper.ballhausost

import de.norm.events.event.EventType
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.lastPathSegment
import de.norm.events.scraper.parseListing
import de.norm.events.scraper.parseTime
import de.norm.events.scraper.textAt
import de.norm.events.scraper.weekdayDayMonth
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.time.Clock
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/**
 * Pure HTML parser for the programme on the Ballhaus Ost's home page (`.programm-desktop`; the
 * `.programm-mobile` accordion repeats it). A `.table-row` is one performance: the weekday and a
 * year-less `16.1.` in `.table-date`, the start in `.table-time` with a `Premiere` beside it, the
 * production's link and title, and the cell after it naming the company or the artist. The year
 * comes from the weekday. A row carries no id of its own, so the key is the production, the date
 * and the clock.
 *
 * A row linking a news post (`/aktuelles/`) is an advice session for artists, not a performance.
 */
class BallhausOstProgrammScraper(
    private val clock: Clock
) {
    private val logger = KotlinLogging.logger {}

    fun scrape(document: Document): List<ScrapedEvent> =
        document
            .select(".programm-desktop .table-row")
            .parseListing(logger, "Ballhaus Ost performance", url = document.location(), ::parseRow)

    private fun parseRow(row: Element): ScrapedEvent? {
        val title = row.textAt(".table-cell a h3")
        val page = row.selectFirst(".table-cell a[href]")?.absUrl("href").blankToNull()
        if (title == null || page == null) {
            logger.warn { "Ballhaus Ost performance without a title or a page ($title, $page), skipping it" }
            return null
        }
        if (PRODUCTION_PATH !in page) {
            logger.info { "Skipping Ballhaus Ost row $title: it links no production ($page)" }
            return null
        }
        val date = date(row)
        val start = parseTime(row.selectFirst(".table-time")?.ownText())
        if (date == null) {
            logger.warn { "Ballhaus Ost performance $title without a date (${row.textAt(".table-date")}), skipping it" }
            return null
        }
        val maker =
            row
                .select(".programmtable-2 > .table-cell:not(.table-time)")
                .lastOrNull()
                ?.takeIf { it.selectFirst("a") == null }
                ?.text()
                .blankToNull()
        val type = if (CONCERT.containsMatchIn(title)) EventType.CONCERT else EventType.SHOW
        return ScrapedEvent(
            title = title,
            subtitle = maker,
            eventType = type.name,
            eventDate = date,
            startTime = start,
            sourceUrl = page,
            sourceId = "${EventSource.BALLHAUS_OST.sourceIdPrefix}${lastPathSegment(page)}-$date-${start?.format(FOUR_DIGIT_CLOCK).orEmpty()}",
            artists = if (type == EventType.CONCERT && maker != null) listOf(ScrapedArtist(name = maker)) else emptyList()
        )
    }

    private fun date(row: Element): LocalDate? {
        val weekday = row.textAt(".table-dayofweek") ?: return null
        val (day, month) = DAY_MONTH.find(row.textAt(".table-day-month").orEmpty())?.destructured ?: return null
        return weekdayDayMonth(weekday, day.toInt(), month.toInt(), clock)
    }

    private companion object {
        const val PRODUCTION_PATH = "/produktion/"
        val DAY_MONTH = Regex("""(\d{1,2})\.(\d{1,2})\.""")
        val CONCERT = Regex("""(?i)\bkonzert""")
        val FOUR_DIGIT_CLOCK: DateTimeFormatter = DateTimeFormatter.ofPattern("HHmm")
    }
}
