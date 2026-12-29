package de.norm.events.scraper.berlinerkriminaltheater

import de.norm.events.event.EventType
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.cssUrlValue
import de.norm.events.scraper.dateCheckedAgainstWeekday
import de.norm.events.scraper.parseGermanDate
import de.norm.events.scraper.parseGermanWeekdayAbbreviation
import de.norm.events.scraper.parseListing
import de.norm.events.scraper.parseTime
import de.norm.events.scraper.resolveUrl
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter

/**
 * Pure parser for `/spielplan/`, one `.stueck-liste` row per performance: `Di ///`, `29.12.2026`, `16:00 Uhr`, the
 * production's page, its format line (`Psychothriller von Sebastian Fitzek`) and the ComfortTicket link. The house
 * has one stage, so the sourceId is the date and the start; a matinee and an evening of one production share the page.
 *
 * A format line that places the night on a ship or in a restaurant, as the `EISKALT` whisky readings on the
 * Restaurantschiff Captn Schillow, is at another house and out of scope (EVENT_SCOPE.md §3.2).
 */
class BerlinerKriminalTheaterSpielplanScraper {
    private val logger = KotlinLogging.logger {}

    fun scrape(
        document: Document,
        baseUrl: String
    ): List<ScrapedEvent> = document.select(ROW).parseListing(logger, "Berliner Kriminal Theater performance", url = baseUrl) { toEvent(it, baseUrl) }

    private fun toEvent(
        row: Element,
        baseUrl: String
    ): ScrapedEvent? {
        val link = row.selectFirst(TITLE) ?: return null
        val title = link.text().blankToNull() ?: return null
        val page = link.absUrl("href").takeIf { it.startsWith("http") } ?: return null
        val date = dateOf(row)
        if (date == null) {
            logger.warn { "Berliner Kriminal Theater row '$title' ($page) has no parseable date, skipping" }
            return null
        }
        val line = row.selectFirst(FORMAT_LINE)?.text().blankToNull()
        if (line != null && ELSEWHERE.containsMatchIn(line)) {
            logger.info { "Dropping Berliner Kriminal Theater row '$title' on $date: played at another house ($line)" }
            return null
        }
        val start = parseTime(row.selectFirst(TIME)?.text()?.let { CLOCK.find(it)?.value })
        return ScrapedEvent(
            title = title,
            subtitle = line,
            eventType = if (line != null && READING.containsMatchIn(line)) EventType.READING.name else EventType.SHOW.name,
            eventDate = date,
            startTime = start,
            imageUrl = cssUrlValue(row.selectFirst(IMAGE)?.attr("style"))?.let { resolveUrl(baseUrl, it) },
            ticketUrl = row.selectFirst(TICKETS)?.absUrl("href")?.takeIf { it.startsWith("http") },
            sourceUrl = page,
            sourceId = sourceIdOf(date, start)
        )
    }

    private fun dateOf(row: Element): LocalDate? {
        val printed = row.selectFirst(DATE)?.text() ?: return null
        val date = parseGermanDate(printed) ?: return null
        val weekday = parseGermanWeekdayAbbreviation(row.selectFirst(WEEKDAY)?.ownText()?.trim())
        return dateCheckedAgainstWeekday(date, weekday, printed)
    }

    private fun sourceIdOf(
        date: LocalDate,
        start: LocalTime?
    ): String = "${EventSource.BERLINER_KRIMINAL_THEATER.sourceIdPrefix}$date${start?.let { "-" + it.format(SHOWING) }.orEmpty()}"

    private companion object {
        const val ROW = ".stueck-wrapper.stueck-liste"
        const val DATE = ".stueck-datum-liste .inner-date"
        const val WEEKDAY = ".stueck-datum-liste .woche"
        const val TIME = ".stueck-datum-liste .uhrzeit"
        const val TITLE = ".stueck-titel h2 a[href]"
        const val FORMAT_LINE = ".stueck-genre"
        const val TICKETS = "a.stueck-link[href]"
        const val IMAGE = ".stueck-img[style]"

        val SHOWING: DateTimeFormatter = DateTimeFormatter.ofPattern("HHmm")
        val CLOCK = Regex("""\d{1,2}:\d{2}""")
        val ELSEWHERE = Regex("""\b(?:auf|an Bord|im|in)\b.*(?:schiff|restaurant)""", RegexOption.IGNORE_CASE)

        /** A reading or a talk, as the `True Crime` evenings of a defence lawyer, is no play. */
        val READING = Regex("""\bLesung\b|\bTrue Crime\b|\bVortrag\b""", RegexOption.IGNORE_CASE)
    }
}
