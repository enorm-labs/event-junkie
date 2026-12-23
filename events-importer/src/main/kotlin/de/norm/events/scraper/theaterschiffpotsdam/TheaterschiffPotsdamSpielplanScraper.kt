package de.norm.events.scraper.theaterschiffpotsdam

import de.norm.events.event.EventType
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.dateCheckedAgainstWeekday
import de.norm.events.scraper.mapEventType
import de.norm.events.scraper.parseGermanWeekday
import de.norm.events.scraper.parseListing
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter

/**
 * Pure parser for the Elementor loop on `/spielplan/`, one item per showing. The fields repeat for tablet and mobile,
 * so each is read by its element id. An item prints `Donnerstag, 31.12.`, the start, the place, the format, the title,
 * a subtitle, a teaser, the image, the showing's own page and the Reservix link; its `tag-12-dezember-2026` class
 * gives the year. The stage is one, so the sourceId is the date and the start: the venue's slugs changed with its
 * rebuild in December 2026 (#7258).
 *
 * A night the ship plays at another house is out of scope (EVENT_SCOPE.md §3.2).
 */
class TheaterschiffPotsdamSpielplanScraper {
    private val logger = KotlinLogging.logger {}

    fun scrape(
        document: Document,
        baseUrl: String
    ): List<ScrapedEvent> =
        document
            .select(CARD)
            .parseListing(logger, "Theaterschiff Potsdam card", url = baseUrl) { toCard(it) }
            .let(::resolveMistypedDays)
            .map { it.event }

    private fun toCard(card: Element): Card? {
        val title = card.field(TITLE) ?: return null
        val page = card.selectFirst(PAGE_LINK)?.absUrl("href")?.takeIf { it.startsWith("http") } ?: return null
        val printed = DATE.find(card.field(DATE_FIELD).orEmpty())
        val weekday = printed?.let { parseGermanWeekday(it.groupValues[1]) }
        val date = printed?.let { dateOf(it, card.className()) }
        if (date == null) {
            logger.warn { "Theaterschiff Potsdam card '$title' ($page) has no parseable date, skipping" }
            return null
        }
        val place = card.field(PLACE)
        if (place != null && !place.contains(HOUSE, ignoreCase = true)) {
            logger.info { "Dropping Theaterschiff Potsdam card '$title' on $date: played at another house ($place)" }
            return null
        }
        val start = CLOCK.find(card.field(TIME_FIELD).orEmpty())?.let { LocalTime.of(it.groupValues[1].toInt(), it.groupValues[2].toInt()) }
        val line = card.field(LINE)
        val subtitle = card.field(SUBTITLE)
        val teaser = card.field(TEASER)
        val event =
            ScrapedEvent(
                title = title,
                subtitle = subtitle,
                description = teaser,
                eventType = typeOf(line, "$title $subtitle $teaser"),
                eventDate = date,
                startTime = start,
                imageUrl = card.selectFirst(IMAGE)?.absUrl("src")?.blankToNull(),
                ticketUrl = card.selectFirst(TICKETS)?.absUrl("href")?.takeIf { it.startsWith("http") },
                sourceUrl = page,
                sourceId = sourceIdOf(date, start)
            )
        return Card(event, weekday)
    }

    private fun dateOf(
        printed: MatchResult,
        classes: String
    ): LocalDate? {
        val year =
            MONTH_TAG
                .find(classes)
                ?.groupValues
                ?.get(1)
                ?.toInt() ?: return null
        val (weekday, day, month) = printed.destructured
        val date = runCatching { LocalDate.of(year, month.toInt(), day.toInt()) }.getOrNull() ?: return null
        return dateCheckedAgainstWeekday(date, parseGermanWeekday(weekday), printed.value)
    }

    /**
     * A card whose weekday disagrees with its date, on a date and start another card holds with the weekday right, is
     * the next or the previous day: the venue printed `Samstag, 29.01.` for Saturday 30 January 2027 beside Friday's
     * 29.01. Without a collision, [dateCheckedAgainstWeekday] has already kept the printed date.
     */
    private fun resolveMistypedDays(cards: List<Card>): List<Card> {
        val agreeing = cards.filter { it.agrees }.map { it.event.eventDate to it.event.startTime }.toSet()
        return cards.map { card ->
            val event = card.event
            if (card.agrees || (event.eventDate to event.startTime) !in agreeing) return@map card
            val day = listOf(1L, -1L).map { event.eventDate.plusDays(it) }.singleOrNull { it.dayOfWeek == card.weekday } ?: return@map card
            logger.warn {
                "Theaterschiff Potsdam card '${event.title}' names a ${card.weekday} on ${event.eventDate}, which another card holds; reading it as $day"
            }
            card.copy(event = event.copy(eventDate = day, sourceId = sourceIdOf(day, event.startTime)))
        }
    }

    private fun sourceIdOf(
        date: LocalDate,
        start: LocalTime?
    ): String = "${EventSource.THEATERSCHIFF_POTSDAM.sourceIdPrefix}$date${start?.let { "-" + it.format(SHOWING) }.orEmpty()}"

    private fun Element.field(elementId: String): String? = selectFirst(".elementor-element-$elementId")?.text().blankToNull()

    private data class Card(
        val event: ScrapedEvent,
        val weekday: DayOfWeek?
    ) {
        val agrees: Boolean get() = weekday == null || event.eventDate.dayOfWeek == weekday
    }

    private companion object {
        const val CARD = "[data-elementor-type=loop-item]"
        const val DATE_FIELD = "d1311a0"
        const val TIME_FIELD = "eec476d"
        const val PLACE = "d47db50"
        const val LINE = "dd375ea"
        const val TITLE = "08d6d69"
        const val SUBTITLE = "42b28ee"
        const val TEASER = "846190c"
        const val PAGE_LINK = ".elementor-element-08d6d69 a[href]"
        const val TICKETS = ".elementor-element-de7d203 a[href]"
        const val IMAGE = ".elementor-widget-theme-post-featured-image img[src]"
        const val HOUSE = "Theaterschiff"

        val SHOWING: DateTimeFormatter = DateTimeFormatter.ofPattern("HHmm")
        val DATE = Regex("""([A-Za-zäöüÄÖÜ]+),?\s+(\d{1,2})\.(\d{1,2})\.""")
        val MONTH_TAG = Regex("""\btag-\d{1,2}-[a-zäöü]+-(\d{4})\b""")
        val CLOCK = Regex("""\b(\d{1,2}):(\d{2})\b""")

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
