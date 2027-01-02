package de.norm.events.scraper.urania

import de.norm.events.event.EventType
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.childrensShowPhrase
import de.norm.events.scraper.cleanEventTitle
import de.norm.events.scraper.forChildrenIf
import de.norm.events.scraper.hrefAt
import de.norm.events.scraper.inferVenueFormatType
import de.norm.events.scraper.parseTitleStatus
import de.norm.events.scraper.stripTitleStatusMarker
import de.norm.events.scraper.textAt
import de.norm.events.slug.SlugGenerator
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.time.LocalDate

/**
 * Pure HTML parser for the Urania's `/kalender-externe-events/` page, the nights other organisers put on in the house (#8006).
 *
 * The markup is the one [UraniaCalendarPageScraper] reads, but an item has no Urania page: it links the organiser's own site, which
 * is never fetched, and a ticket shop. So the calendar page is the [ScrapedEvent.sourceUrl] of every row, and the `sourceId` is the
 * date, the clock and the title's slug. The slug leaves out a status word, so a cancelled night keeps its row.
 *
 * The title can be an act (`Miss Allie`), a show (`Cinderella`) or a podcast (`Ulle & Rick`), and nothing says which. So a row
 * bills nobody, and its type comes from a format the item names, or is `OTHER`.
 *
 * @see UraniaWebsiteImporter for the HTTP fetch orchestrator.
 */
class UraniaOtherOrganisersPageScraper {
    private val logger = KotlinLogging.logger {}

    /** @param pageUrl the URL the document was fetched from, which every row links. */
    fun scrape(
        document: Document,
        pageUrl: String
    ): List<ScrapedEvent> {
        val events = uraniaCalendarItems(document, logger) { item, date -> parseItem(item, date, pageUrl) }
        logger.info { "Found ${events.size} event(s) of other organisers on the Urania calendar" }
        return events
    }

    private fun parseItem(
        item: Element,
        date: LocalDate,
        pageUrl: String
    ): ScrapedEvent? {
        val cleanedTitle = item.textAt("h3.o-h3")?.let { cleanEventTitle(it) }
        val title = cleanedTitle?.text
        if (title.isNullOrBlank()) {
            logger.warn { "Urania calendar item on $date has no title, skipping" }
            return null
        }
        // On a cancelled night the format line holds the notice to the ticket holders.
        val cancelled = parseTitleStatus(title) != null
        val format = item.textAt("h6.o-h6")?.takeIf { it.isNotBlank() && !cancelled }
        val billing = item.textAt(".c-event-calendar-item_content_text")?.takeIf { it.isNotBlank() }
        if (isParticipationFormat(format)) {
            logger.info { "Skipping Urania workshop or guided walk '$title' ($format): out of scope" }
            return null
        }
        val clock = uraniaClock(item)
        val subtitle = format ?: billing
        return ScrapedEvent(
            title = title,
            subtitle = subtitle,
            eventType = inferVenueFormatType(title, listOfNotNull(format, billing).joinToString(" "), FORMATS),
            eventDate = date,
            startTime = clock,
            sourceUrl = pageUrl,
            sourceId =
                "${EventSource.URANIA.sourceIdPrefix}extern-$date-${clock?.toString()?.replace(":", "") ?: "0000"}-" +
                    SlugGenerator.slugify(stripTitleStatusMarker(title)),
            ticketUrl = item.hrefAt(".c-event-calendar-item_ticket-link a"),
            soldOut = cleanedTitle.soldOut,
            houseDefaultsApply = false
        ).forChildrenIf(childrensShowPhrase(title, subtitle))
    }

    private companion object {
        /** The formats the organisers name, checked in this order before the shared title words. */
        val FORMATS =
            linkedMapOf(
                "film tour" to EventType.SCREENING.name,
                "film festival" to EventType.SCREENING.name,
                "ballett" to EventType.SHOW.name,
                "theaterstück" to EventType.SHOW.name,
                "revue show" to EventType.SHOW.name,
                "tribute show" to EventType.CONCERT.name,
                "hörspiel" to EventType.READING.name,
                "podcast" to EventType.READING.name
            )
    }
}
