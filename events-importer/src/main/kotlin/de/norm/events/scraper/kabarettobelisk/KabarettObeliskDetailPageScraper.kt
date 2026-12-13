package de.norm.events.scraper.kabarettobelisk

import de.norm.events.scraper.EventSource
import de.norm.events.scraper.RESERVIX_EVENT_ID
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.imgSrcAt
import de.norm.events.scraper.parseClockPrefix
import de.norm.events.scraper.parseIsoDate
import de.norm.events.scraper.parsePriceValue
import de.norm.events.scraper.textAt
import de.norm.events.scraper.textLines
import org.jsoup.nodes.Document

/**
 * Pure parser for one Reservix event page, `/tickets-<slug>/e<id>`: the blurb, the start and the
 * shop's "Tickets ab … €", the cheapest online ticket, fees included. The blurb keeps the venue's
 * own line breaks. The billing is the listing's, so the title here is only the page's `h1`.
 */
class KabarettObeliskDetailPageScraper {
    fun scrape(
        document: Document,
        url: String
    ): ScrapedEvent? {
        val id = RESERVIX_EVENT_ID.find(url)?.groupValues?.get(1)
        val title = document.textAt("h1")
        val dateTime = document.selectFirst("time.c-event-date[datetime]")?.attr("datetime").orEmpty()
        val date = parseIsoDate(dateTime)
        if (id == null || title == null || date == null) return null
        val blurb =
            document
                .selectFirst(".c-compact-info__event-text .c-text__paragraph")
                ?.textLines(keepBlankLines = true)
                .orEmpty()
                .joinToString("\n")
                .replace(BLANK_LINES, "\n\n")
                .trim()
        return ScrapedEvent(
            title = title,
            description = blurb.ifEmpty { null },
            eventDate = date,
            startTime = parseClockPrefix(dateTime.substringAfter("T")),
            imageUrl = document.imgSrcAt(".c-ticket-fan img"),
            sourceUrl = url,
            sourceId = "${EventSource.KABARETT_OBELISK.sourceIdPrefix}$id",
            ticketUrl = url,
            pricePresale = parsePriceValue(document.textAt(".c-ticket-fan__price-info"))
        )
    }

    private companion object {
        val BLANK_LINES = Regex("""\n{3,}""")
    }
}
