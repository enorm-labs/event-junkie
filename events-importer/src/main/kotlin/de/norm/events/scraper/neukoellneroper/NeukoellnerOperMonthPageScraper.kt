package de.norm.events.scraper.neukoellneroper

import de.norm.events.event.EventType
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.hasFreeEntryPhrase
import de.norm.events.scraper.lastPathSegment
import de.norm.events.scraper.parseIsoDate
import de.norm.events.scraper.parseListing
import de.norm.events.scraper.parseTime
import de.norm.events.scraper.textAt
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.time.format.DateTimeFormatter

/**
 * Pure HTML parser for one month of the Neuköllner Oper's programme (`/spielplan/?month=<n>`, WordPress).
 * A `div.event-grid__row` is one performance: the date and the start as `time[datetime]`, the title
 * linking the production's page (`/performance/<slug>/`), and a ticket cell that holds the shop
 * link, an `Ausverkauft` button or a note such as `Die Veranstaltung ist kostenfrei`. A row has
 * no id of its own, so the key is the production, the date and the clock.
 */
class NeukoellnerOperMonthPageScraper {
    private val logger = KotlinLogging.logger {}

    fun scrape(
        document: Document,
        baseUrl: String
    ): List<ScrapedEvent> =
        document
            .select(".event-grid .event-grid__row")
            .parseListing(logger, "Neuköllner Oper performance", url = baseUrl, parse = ::parseRow)

    private fun parseRow(row: Element): ScrapedEvent? {
        val link = row.selectFirst(".event-grid__row--title h2 a[href]") ?: return null
        val title = link.text().blankToNull() ?: return null
        val page = link.absUrl("href").blankToNull() ?: return null
        val eventDate = row.selectFirst(".event-grid__row--date .h2 time[datetime]")?.attr("datetime")?.let(::parseIsoDate)
        if (eventDate == null) {
            logger.warn { "Neuköllner Oper performance $title without a date, skipping it" }
            return null
        }
        val start = parseTime(row.selectFirst(".event-grid__row--date .entry-meta span time[datetime]")?.attr("datetime"))
        val tickets = row.selectFirst(".event-grid__row--tickets")
        val note = tickets?.textAt("p")
        val soldOut = tickets?.selectFirst(".button.bgcolor-red") != null
        return ScrapedEvent(
            title = title,
            eventType = EventType.SHOW.name,
            typeIsFallback = true,
            eventDate = eventDate,
            startTime = start,
            sourceUrl = page,
            sourceId = "${EventSource.NEUKOELLNER_OPER.sourceIdPrefix}${lastPathSegment(page)}-$eventDate-${start?.format(FOUR_DIGIT_CLOCK).orEmpty()}",
            ticketUrl = tickets?.selectFirst("a[href]")?.absUrl("href")?.blankToNull(),
            soldOut = soldOut,
            // `Die Veranstaltung ist kostenfrei` is the house's wording, which the shared phrases do not hold.
            free = hasFreeEntryPhrase(note) || FREE_NOTE.containsMatchIn(note.orEmpty()),
            statusNote = note?.takeUnless { soldOut }
        )
    }

    private companion object {
        val FOUR_DIGIT_CLOCK: DateTimeFormatter = DateTimeFormatter.ofPattern("HHmm")
        val FREE_NOTE = Regex("""\bist\s+kostenfrei\b""", RegexOption.IGNORE_CASE)
    }
}
