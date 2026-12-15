package de.norm.events.scraper.flughafentempelhof

import de.norm.events.scraper.DOORS_LABELS
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.buildArtistsForEventType
import de.norm.events.scraper.euroAmounts
import de.norm.events.scraper.labelledClock
import de.norm.events.scraper.paragraphText
import de.norm.events.scraper.parseGermanDate
import de.norm.events.scraper.textAt
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

/**
 * One `sf_event_mgt` event page: the `.event-detail-metadata` row holds the tag, the organiser, the full date, the time
 * and the room, `.event-description` the prose, and `.event-detail-program` the doors and the price.
 *
 * The ticket link is the first outside link in `.event-detail-ticketarea`, a Live Nation page or a Universe embed.
 * The operator, Tempelhof Projekt, organises its own talk series, so it is the house and not a promoter.
 */
class FlughafenTempelhofDetailPageScraper {
    private val logger = KotlinLogging.logger {}

    fun scrape(
        document: Document,
        sourceUrl: String
    ): ScrapedEvent? {
        val content = document.selectFirst(".frame-type-sfeventmgt_pieventdetail") ?: document.body()
        val title = content.textAt("h1.event-detail-title")
        val eventDate = content.textAt(".event-detail-date")?.let { GERMAN_DATE.find(it)?.value }?.let(::parseGermanDate)
        if (title == null || eventDate == null) {
            logger.warn { "Event page '$title' has no title or no date, skipping" }
            return null
        }
        val eventType = thfEventType(content.textAt(".event-detail-tag"))
        val (act, tour) = splitThfTitle(title, eventType)
        val program = content.textAt(".event-detail-program")
        val admission =
            program?.let {
                ADMISSION
                    .find(it)
                    ?.groupValues
                    ?.get(1)
                    ?.trim()
                    ?.blankToNull()
            }
        return ScrapedEvent(
            title = act,
            subtitle = tour,
            description = content.select(".event-description p").paragraphText() ?: content.textAt(".event-teaser"),
            eventType = eventType,
            eventDate = eventDate,
            doorsTime = labelledClock(program, DOORS_LABELS),
            startTime = thfStartTime(content.textAt(".event-detail-time")),
            imageUrl = content.selectFirst(".event-detail-intro img[src]")?.absUrl("src")?.blankToNull(),
            sourceUrl = sourceUrl,
            sourceId = thfSourceId(sourceUrl),
            ticketUrl = ticketUrl(content),
            pricePresale = euroAmounts(admission).firstOrNull(),
            priceNote = admission,
            artists = buildArtistsForEventType(act, tour, eventType),
            room = content.textAt(".event-detail-location"),
            promoters = listOfNotNull(content.textAt(".event-detail-organisator")?.takeUnless { HOUSE.containsMatchIn(it) })
        )
    }

    private fun ticketUrl(content: Element): String? =
        content
            .select(".event-detail-ticketarea a[href]")
            .map { it.absUrl("href") }
            .firstOrNull { it.startsWith("http") && "thf-berlin.de" !in it }

    private companion object {
        val GERMAN_DATE = Regex("""\d{1,2}\.\d{1,2}\.\d{4}""")

        /** `Eintritt: 5 Euro; ermäßigt 3 Euro`, up to the next label or the end. */
        val ADMISSION = Regex("""Eintritt\s*:\s*(.+?)(?=\s+\p{L}+\s*:|$)""", RegexOption.IGNORE_CASE)

        val HOUSE = Regex("""tempelhof\s+projekt""", RegexOption.IGNORE_CASE)
    }
}
