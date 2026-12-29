package de.norm.events.scraper.theaterjaro

import de.norm.events.event.EventType
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.H_MM_CLOCK
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.collapseWhitespace
import de.norm.events.scraper.dateOrNull
import de.norm.events.scraper.forChildren
import de.norm.events.scraper.lastPathSegment
import de.norm.events.scraper.parseClock
import de.norm.events.scraper.parseGermanDayMonth
import de.norm.events.scraper.parseListing
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.time.LocalDate

/**
 * Pure HTML parser for Theater JARO's Spielplan (`/spielplan/`). Each `h3` names a month and its year
 * (`Dezember 2026`), and the `div.scheduleMonth` after it holds a `div.line` per performance: the day
 * (`Do. 24. Dezember`), the time, the play linked to its page, and the age range (`Ab 3 – 8 Jahre`). A morning
 * performance often links no shop, because groups reserve by e-mail.
 *
 * The house plays only for children, so every row is a show marked `for-children` (EVENT_SCOPE.md §3.5),
 * with the age range as the venue's phrase.
 */
class TheaterJaroSpielplanScraper {
    private val logger = KotlinLogging.logger {}

    fun scrape(
        document: Document,
        baseUrl: String
    ): List<ScrapedEvent> = document.select("div.scheduleMonth div.line").parseListing(logger, "Theater JARO performance", url = baseUrl, ::parseRow)

    private fun parseRow(row: Element): ScrapedEvent? {
        val play = row.selectFirst("span.repertoire a[href]")
        val title = play?.text()?.replace(NEW_PLAY, "").blankToNull()
        val playUrl = play?.absUrl("href").blankToNull()
        val date = rowDate(row)
        if (title == null || playUrl == null || date == null) {
            logger.warn { "Theater JARO row without a play or a readable date ('${row.text()}'), skipping it" }
            return null
        }
        val time = H_MM_CLOCK.find(row.selectFirst("span.time")?.text().orEmpty())?.value?.let(::parseClock)
        val ages =
            row
                .selectFirst("span.repertoire span.small")
                ?.text()
                ?.collapseWhitespace()
                .blankToNull()
        return ScrapedEvent(
            title = title,
            eventType = EventType.SHOW.name,
            eventDate = date,
            startTime = time,
            sourceUrl = playUrl,
            sourceId = "${EventSource.THEATER_JARO.sourceIdPrefix}${lastPathSegment(playUrl)}-$date-${time?.toString()?.replace(":", "") ?: "day"}",
            ticketUrl = row.selectFirst("span.location a[href*=firstvoucher]")?.absUrl("href").blankToNull()
        ).forChildren(ages ?: HOUSE_AUDIENCE)
    }

    /** The row's day and month, in the year of the `h3` before its month block. */
    private fun rowDate(row: Element): LocalDate? {
        val heading =
            row
                .closest("div.scheduleMonth")
                ?.previousElementSibling()
                ?.takeIf { it.normalName() == "h3" }
                ?.text()
        val year = heading?.let(YEAR::find)?.value?.toInt() ?: return null
        val (day, month) = DAY_MONTH.find(row.selectFirst("span.date")?.text().orEmpty())?.destructured ?: return null
        val monthDay = parseGermanDayMonth(day, month) ?: return null
        return dateOrNull { monthDay.atYear(year) }
    }

    private companion object {
        val YEAR = Regex("""\b\d{4}\b""")

        /** A new play is billed `Neu: <title>`, and the marker is not part of the title. */
        val NEW_PLAY = Regex("""^Neu:\s*""")
        val DAY_MONTH = Regex("""(\d{1,2})\.\s*(\p{L}+)""")

        /** The site's own line under its name, for a row that gives no age range. */
        const val HOUSE_AUDIENCE = "Für Kinder"
    }
}
