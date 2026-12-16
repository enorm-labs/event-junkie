package de.norm.events.scraper.theaterschiffpotsdam

import de.norm.events.common.BERLIN
import de.norm.events.event.EventType
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.mapEventType
import de.norm.events.scraper.parseListing
import de.norm.events.scraper.weekdayDayMonth
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.time.Clock
import java.time.LocalTime
import java.time.format.DateTimeFormatter

/**
 * Pure parser for one page of the Oxygen dynamic list on `/spielplan-tickets/`. The builder gives its fields no classes,
 * so each is read by its `data-id`. A card prints a year-less `FR 18.12.` and the start, the title, a line that is either
 * the format (`Show`) or a guest venue, a subtitle, a teaser, the image as a background and the Reservix link. Every
 * date of a run links the same production page, so the sourceId adds the date and the start to the page's slug.
 *
 * A night the ship plays on land at another house (`Theaterschiff an Land zu Gast in der französischen Kirche`) is out of
 * scope (EVENT_SCOPE.md §3.2).
 */
class TheaterschiffPotsdamSpielplanScraper(
    /** Clock for the year inference; override in tests. */
    private val clock: Clock = Clock.system(BERLIN)
) {
    private val logger = KotlinLogging.logger {}

    fun scrape(
        document: Document,
        baseUrl: String
    ): List<ScrapedEvent> =
        document
            .select(CARD)
            .parseListing(logger, "Theaterschiff Potsdam card", url = baseUrl) { toScrapedEvent(it) }
            .filterNotNull()

    private fun toScrapedEvent(card: Element): ScrapedEvent? {
        val title = card.field(TITLE) ?: return null
        val page = card.selectFirst(PAGE_LINK)?.absUrl("href")?.takeIf { it.startsWith("http") } ?: return null
        val slug = SLUG.find(page)?.groupValues?.get(1) ?: return null
        val date =
            DATE.matchEntire(card.field(DATE_FIELD).orEmpty())?.let {
                weekdayDayMonth(it.groupValues[1], it.groupValues[2].toInt(), it.groupValues[3].toInt(), clock)
            }
        if (date == null) {
            logger.warn { "Theaterschiff Potsdam card '$title' ($page) has no parseable date, skipping" }
            return null
        }
        val start = CLOCK.find(card.field(TIME_FIELD).orEmpty())?.let { LocalTime.of(it.groupValues[1].toInt(), it.groupValues[2].toInt()) }
        val line = card.field(LINE)
        if (line != null && GUEST_VENUE.containsMatchIn(line)) {
            logger.info { "Dropping Theaterschiff Potsdam card '$title' on $date: played at another house ($line)" }
            return null
        }
        val subtitle = card.field(SUBTITLE)
        val teaser = card.field(TEASER)
        return ScrapedEvent(
            title = title,
            subtitle = subtitle,
            description = teaser,
            eventType = typeOf(line, "$title $subtitle $teaser"),
            eventDate = date,
            startTime = start,
            imageUrl =
                card
                    .selectFirst(IMAGE)
                    ?.attr("style")
                    ?.let { BACKGROUND.find(it) }
                    ?.groupValues
                    ?.get(1),
            ticketUrl = card.selectFirst(TICKETS)?.absUrl("href")?.takeIf { it.startsWith("http") },
            sourceUrl = page,
            sourceId = "${EventSource.THEATERSCHIFF_POTSDAM.sourceIdPrefix}$slug-$date${start?.let { "-" + it.format(SHOWING) }.orEmpty()}"
        )
    }

    private fun Element.field(dataId: String): String? = selectFirst("[data-id^=$dataId-]")?.text().blankToNull()

    private companion object {
        const val CARD = ".oxy-dynamic-list > .ct-div-block"
        const val DATE_FIELD = "span-23"
        const val TIME_FIELD = "span-47"
        const val TITLE = "span-73"
        const val LINE = "span-119"
        const val SUBTITLE = "span-85"
        const val TEASER = "span-97"
        const val PAGE_LINK = "[data-id^=span-131-] a[href]"
        const val TICKETS = "a[data-id^=link-137-][href]"
        const val IMAGE = "[data-id^=div_block-53-][style]"

        val SHOWING: DateTimeFormatter = DateTimeFormatter.ofPattern("HHmm")
        val SLUG = Regex("""/repertoire-2/([^/?#]+)/?$""")
        val DATE = Regex("""([A-Za-z]{2})\.?\s+(\d{1,2})\.(\d{1,2})\.""")
        val CLOCK = Regex("""\b(\d{1,2}):(\d{2})\b""")
        val BACKGROUND = Regex("""background-image:\s*url\(['"]?([^'")]+)['"]?\)""")
        val GUEST_VENUE = Regex("""\bzu Gast\b|\ban Land\b""", RegexOption.IGNORE_CASE)

        /** The house's words, read in this order: a reading with music is a reading, a chanson theatre concert a show. */
        val TEXT_TYPES =
            listOf(
                Regex("""\bLesung\b|\bliest\b""", RegexOption.IGNORE_CASE) to EventType.READING.name,
                Regex("""Theater|Chanson|zirk|zirz|Akrobatik|Artist""", RegexOption.IGNORE_CASE) to EventType.SHOW.name,
                Regex("""Konzert|\bJazz""", RegexOption.IGNORE_CASE) to EventType.CONCERT.name
            )

        fun typeOf(
            line: String?,
            text: String
        ): String =
            mapEventType(line)
                ?: TEXT_TYPES.firstOrNull { (words, _) -> words.containsMatchIn(text) }?.second
                ?: EventType.SHOW.name
    }
}
