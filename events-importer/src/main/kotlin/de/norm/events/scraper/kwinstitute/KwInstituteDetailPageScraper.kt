package de.norm.events.scraper.kwinstitute

import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.UNRESOLVED_EVENT_DATE
import de.norm.events.scraper.descriptionText
import de.norm.events.scraper.detectFree
import de.norm.events.scraper.parseEventStatus
import de.norm.events.scraper.parsePriceValue
import de.norm.events.scraper.parseTime
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

/**
 * Pure HTML parser for a KW event page, English or German. It adds what the teaser lacks: the
 * description, the full photo, the room, the admission line and the registration link.
 *
 * The info block is a run of `h3` labels, each over one `p`. `Admission` reads `Free admission`,
 * `SOLD OUT, Potentially remaining tickets on site` or a price. The doors time hides in the
 * accessibility notes, `Entrance starts at 19:45.`, and only the English page is read for it.
 */
class KwInstituteDetailPageScraper {
    fun scrape(
        document: Document,
        sourceUrl: String
    ): ScrapedEvent? {
        val (title, subtitle) = titleLines(document.selectFirst(".block--stage h1")) ?: return null
        val info =
            document.select(".block--info__item").associate {
                it
                    .selectFirst("h3")
                    ?.text()
                    .orEmpty()
                    .lowercase() to it
            }
        val admission =
            info
                .firstOf("admission", "eintritt")
                ?.selectFirst("p")
                ?.text()
                ?.trim()
                ?.ifEmpty { null }
        val price = parsePriceValue(admission)
        return ScrapedEvent(
            title = title,
            subtitle = subtitle,
            description = description(document),
            eventDate = UNRESOLVED_EVENT_DATE,
            doorsTime = ENTRANCE.find(document.text())?.let { parseTime(it.groupValues[1]) },
            room =
                info
                    .firstOf("venue", "ort")
                    ?.text()
                    ?.substringAfter(HOUSE_PREFIX, "")
                    ?.trim()
                    ?.ifEmpty { null },
            imageUrl = document.selectFirst(".block--stage img[data-srcset]")?.let(::widestImage),
            sourceUrl = sourceUrl,
            sourceId = kwSourceId(sourceUrl),
            ticketUrl = listOfNotNull(info.firstOf("registration", "anmeldung"), info.firstOf("admission", "eintritt")).firstNotNullOfOrNull { ticketLink(it) },
            pricePresale = price,
            priceNote = admission?.takeIf { price != null },
            soldOut = admission != null && SOLD_OUT.containsMatchIn(admission),
            free = detectFree(pricePresale = price, priceNote = admission),
            status = admission?.let(::parseEventStatus) ?: "SCHEDULED"
        )
    }

    /** The description: every paragraph of the text blocks, bold and italic kept (the works are set in italic). */
    fun description(document: Document): String? =
        document
            .select(".block--text .block__content > p")
            .mapNotNull { it.descriptionText(keepMarkup = true) }
            .joinToString("\n\n")
            .ifBlank { null }

    private fun Map<String, Element>.firstOf(vararg labels: String): Element? = labels.firstNotNullOfOrNull { this[it] }

    private fun ticketLink(item: Element): String? = item.selectFirst("a[href^=http]")?.absUrl("href")?.ifEmpty { null }

    private companion object {
        const val HOUSE_PREFIX = "KW Institute for Contemporary Art,"
        val ENTRANCE = Regex("""Entrance starts at (\d{1,2}:\d{2})""")
        val SOLD_OUT = Regex("""sold out|ausverkauft""", RegexOption.IGNORE_CASE)
    }
}
