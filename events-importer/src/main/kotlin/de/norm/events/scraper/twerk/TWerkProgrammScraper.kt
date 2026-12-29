package de.norm.events.scraper.twerk

import de.norm.events.common.BERLIN
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.WHITESPACE
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.forChildrenIf
import de.norm.events.scraper.lastPathSegment
import de.norm.events.scraper.parseGermanMonthAbbreviation
import de.norm.events.scraper.textAt
import de.norm.events.scraper.weekdayDayMonth
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.time.Clock
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter

/**
 * Pure HTML parser for the T-Werk front page, which lists the whole programme, half a year ahead.
 * A `div.subcolumns` is one date: `.date` (`Di. 15. Dez.`, no year), `.time` (`19:30 Uhr`, with a
 * note such as `PREMIERE` after it), `.title` with the age (`(5+)`), `.company`, and the ticket link.
 * The year comes from the weekday. A second show on the same day is a `sameday` row with no
 * `.date`, so it takes the date of the row before it. An `ausverkauft` row is sold out.
 *
 * The production URL is per production, so its slug, the day and the clock key the row.
 */
class TWerkProgrammScraper(
    /** Clock for the year the weekday decides; override in tests. */
    private val clock: Clock = Clock.system(BERLIN)
) {
    private val logger = KotlinLogging.logger {}

    fun scrape(document: Document): List<ScrapedEvent> {
        var day: LocalDate? = null
        val events =
            document.select("div.subcolumns[onclick]").mapNotNull { row ->
                row.textAt(".date")?.let { text ->
                    day = parseDate(text) ?: run {
                        logger.warn { "Skipping T-Werk date '$text': not a weekday, day and month" }
                        null
                    }
                }
                day?.let { parseRow(row, it) }
            }
        logger.info { "Found ${events.size} T-Werk date(s)" }
        return events.filterNot { event ->
            isOutOfScope(event).also { out -> if (out) logger.info { "Skipping T-Werk date ${event.sourceId}: out of scope" } }
        }
    }

    private fun parseRow(
        row: Element,
        date: LocalDate
    ): ScrapedEvent? {
        val url =
            PRODUCTION
                .find(row.attr("onclick"))
                ?.groupValues
                ?.get(1)
                ?.blankToNull() ?: return null
        val title = row.textAt(".title")?.replace(WHITESPACE, " ") ?: return null
        val time = TIME.find(row.textAt(".time").orEmpty())
        val start = time?.groupValues?.get(1)?.let { LocalTime.parse(it, CLOCK) }
        val note = time?.groupValues?.get(2)?.blankToNull()
        val company = row.textAt(".company")
        return ScrapedEvent(
            title = title,
            subtitle = listOfNotNull(company, note).joinToString(" · ").blankToNull(),
            eventDate = date,
            startTime = start,
            sourceUrl = url,
            sourceId = "${EventSource.T_WERK.sourceIdPrefix}${lastPathSegment(url)}-${date.format(DAY)}${start?.let { "-" + it.format(HOUR) }.orEmpty()}",
            ticketUrl = row.selectFirst(".ticket a[href^=http]")?.absUrl("href")?.blankToNull(),
            soldOut = row.hasClass("ausverkauft")
        ).forChildrenIf(CHILD_AGE.find(title)?.value)
    }

    private fun parseDate(text: String): LocalDate? {
        val match = DATE.find(text) ?: return null
        val (weekday, day, month) = match.destructured
        val monthNumber = parseGermanMonthAbbreviation(month)?.value ?: return null
        return weekdayDayMonth(weekday, day.toInt(), monthNumber, clock)
    }

    private companion object {
        val PRODUCTION = Regex("""updateHref\('([^']+)'\)""")
        val DATE = Regex("""^(\p{L}{2})\.?\s+(\d{1,2})\.\s*(\p{L}+)\.?""")
        val TIME = Regex("""(\d{1,2}:\d{2})\s*Uhr\s*(.*)""")
        val CLOCK: DateTimeFormatter = DateTimeFormatter.ofPattern("H:mm")
        val DAY: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd")
        val HOUR: DateTimeFormatter = DateTimeFormatter.ofPattern("HHmm")
    }
}

/**
 * A date the house lists but does not stage as a show (EVENT_SCOPE.md §3.2): Ecstatic Dance Potsdam,
 * a `Tanzworkshop` without alcohol, phones or talk that everyone dances at.
 */
private fun isOutOfScope(event: ScrapedEvent): Boolean =
    event.subtitle?.let { WORKSHOP.containsMatchIn(it) } == true || ECSTATIC_DANCE.containsMatchIn(event.title)

/** An age under ten in the title: `Murmels Reise (4+)`. */
private val CHILD_AGE = Regex("""\([1-9]\+\)""")
private val WORKSHOP = Regex("""\bworkshop\b""", RegexOption.IGNORE_CASE)
private val ECSTATIC_DANCE = Regex("""\becstatic dance\b""", RegexOption.IGNORE_CASE)
