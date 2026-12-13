package de.norm.events.scraper.pirschheide

import de.norm.events.event.EventType
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.cleanEventTitle
import de.norm.events.scraper.parseListing
import de.norm.events.scraper.parsePriceValue
import de.norm.events.scraper.parseTime
import de.norm.events.scraper.withFrameActs
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.time.Duration
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/**
 * Pure parser for the event cards on `/pages/events`. A card prints the date as `dd.MM.yy`, `Einlass` and `Beginn`
 * clocks, the lowest presale price (`Von 21,00 €` when a night sells several tiers), the title and the poster.
 *
 * The house fills `Einlass` even when it opens with the start, as one minute before it or the same clock, and such a doors
 * time is dropped. The site files no category: the house runs party nights, so a night is a party unless its title bills a
 * rock night or a concert.
 */
class PirschheideListingPageScraper {
    private val logger = KotlinLogging.logger {}

    fun scrape(
        document: Document,
        baseUrl: String
    ): List<ScrapedEvent> =
        document
            .select(CARD)
            .parseListing(logger, "Pirschheide event card", url = baseUrl) { toScrapedEvent(it) }
            .distinctBy { it.sourceId }

    private fun toScrapedEvent(card: Element): ScrapedEvent? {
        val link = card.selectFirst(TITLE_LINK) ?: return null
        val url = link.absUrl("href").substringBefore('?').takeIf { it.startsWith("http") } ?: return null
        val handle = HANDLE.find(url)?.groupValues?.get(1) ?: return null
        val cleaned = cleanEventTitle(link.text())
        val title = cleaned.text.blankToNull() ?: return null
        val date =
            card
                .selectFirst(DATE)
                ?.ownText()
                ?.trim()
                ?.let { runCatching { LocalDate.parse(it, DATE_FORMAT) }.getOrNull() } ?: return null
        val start = parseTime(card.selectFirst(START)?.text())
        val doors = parseTime(card.selectFirst(DOORS)?.text())?.takeUnless { start != null && Duration.between(it, start) < MIN_DOORS_GAP }
        val type = if (CONCERT.containsMatchIn(title)) EventType.CONCERT.name else EventType.PARTY.name
        return ScrapedEvent(
            title = title,
            eventType = type,
            typeIsFallback = true,
            eventDate = date,
            doorsTime = doors,
            startTime = start,
            imageUrl =
                card
                    .selectFirst(IMAGE)
                    ?.absUrl("src")
                    ?.substringBefore("&width=")
                    ?.takeIf { it.startsWith("http") },
            sourceUrl = url,
            sourceId = "${EventSource.PIRSCHHEIDE.sourceIdPrefix}$handle",
            ticketUrl = url,
            pricePresale = parsePriceValue(card.selectFirst(PRICE)?.text()),
            soldOut = cleaned.soldOut,
            artists = if (type == EventType.CONCERT.name) withFrameActs(title.replace(TRAILING_YEAR, "")).orEmpty() else emptyList()
        )
    }

    private companion object {
        const val CARD = "div.card-event"
        const val TITLE_LINK = "h3.card__heading a[href*=/products/]"
        const val DATE = ".card-event__date-full-mobile"
        const val DOORS = ".card-event__time-einlass p:last-child"
        const val START = ".card-event__time-begin p:last-child"
        const val PRICE = ".card-event__price .price__regular .price-item--regular"
        const val IMAGE = ".card__media img[src]"

        val DATE_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM.yy")
        val HANDLE = Regex("""/products/([a-z0-9-]+)$""")
        val MIN_DOORS_GAP: Duration = Duration.ofMinutes(2)
        val CONCERT = Regex("""\bRocknacht\b|\bKonzert\b""", RegexOption.IGNORE_CASE)
        val TRAILING_YEAR = Regex("""\s+\d{4}$""")
    }
}
