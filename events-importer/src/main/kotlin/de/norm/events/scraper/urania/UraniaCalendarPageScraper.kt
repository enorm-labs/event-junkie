package de.norm.events.scraper.urania

import de.norm.events.event.EventType
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.attrAt
import de.norm.events.scraper.cleanEventTitle
import de.norm.events.scraper.extractEventSlug
import de.norm.events.scraper.hrefAt
import de.norm.events.scraper.mapSkippingFailures
import de.norm.events.scraper.parseTime
import de.norm.events.scraper.resolveUrl
import de.norm.events.scraper.textAt
import io.github.oshai.kotlinlogging.KLogger
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.time.LocalDate
import java.time.LocalTime

/**
 * Pure HTML parser for the Urania's `/kalender/` page — the whole upcoming programme,
 * server-rendered in one page, no pagination.
 *
 * Events group under `div.c-event-calendar_day[data-day]`, whose attribute states the full date
 * in one machine-readable token (`03-do-09-2026` — day, weekday, month, year), read directly
 * rather than combining a month heading with a day cell; a day may hold more than one event.
 * Each `div.c-event-calendar-item` carries a clock, the programme strand (`h5`), the title
 * (`h3`), the format (`h6`), the billed speakers, a Reservix ticket link, and the link to its
 * own `/event/<slug>/` page.
 *
 * The site's `/wp-json/reservixapi/v1/events` endpoint was evaluated and rejected despite
 * ADR-007's JSON preference: the same 17 events, but no urania.de event URL — only the external
 * ticket link — and no format label or concession prices, a bare `minPrice` instead. The
 * rendered pages are richer and the only source stating the canonical URLs.
 *
 * **No source states which hall an event is in.** Neither the calendar, the event pages, the
 * Reservix shop nor that API name the Humboldtsaal or the Kleistsaal, so events are imported
 * against the house — exactly what all four sources describe.
 *
 * @see UraniaOtherOrganisersPageScraper for the calendar of the other organisers' nights.
 * @see UraniaEventPageScraper for the event pages (description, price, poster).
 * @see UraniaWebsiteImporter for the HTTP fetch orchestrator.
 */
class UraniaCalendarPageScraper {
    private val logger = KotlinLogging.logger {}

    /**
     * Parses every event on the calendar page.
     *
     * @param baseUrl the URL the document was fetched from, for resolving event links.
     */
    fun scrape(
        document: Document,
        baseUrl: String
    ): List<ScrapedEvent> {
        val events = uraniaCalendarItems(document, logger) { item, date -> parseItem(item, date, baseUrl) }
        logger.info { "Found ${events.size} event(s) on the Urania calendar" }
        return events
    }

    /** Parses one calendar item into a [ScrapedEvent], or `null` without a link or title. */
    private fun parseItem(
        item: Element,
        date: LocalDate,
        baseUrl: String
    ): ScrapedEvent? {
        val href = item.attrAt("a.c-event-calendar-item_content", "href") ?: return null
        val sourceUrl = resolveUrl(baseUrl, href)
        val slug = extractEventSlug(sourceUrl, "/event/")

        val cleanedTitle = item.textAt("h3.o-h3")?.let { cleanEventTitle(it) }
        val title = cleanedTitle?.text
        if (title.isNullOrBlank()) {
            logger.warn { "Urania calendar item '$slug' has no title, skipping" }
            return null
        }
        val format = item.textAt("h6.o-h6")
        val eventType = uraniaEventType(format, title)
        if (eventType == EventType.OTHER.name && isParticipationFormat(format)) {
            logger.info { "Skipping Urania workshop or guided walk '$title' ($format): out of scope" }
            return null
        }

        return ScrapedEvent(
            title = title,
            subtitle = uraniaSubtitle(series = item.textAt("h5.o-h6"), format = format),
            // The calendar carries no prose; its one text block is the speaker billing.
            eventType = eventType,
            eventDate = date,
            startTime = uraniaClock(item),
            sourceUrl = sourceUrl,
            sourceId = "${EventSource.URANIA.sourceIdPrefix}$slug",
            ticketUrl = item.hrefAt(".c-event-calendar-item_ticket-link a"),
            soldOut = cleanedTitle.soldOut,
            artists = uraniaSpeakers(item.textAt(".c-event-calendar-item_content_text"), eventType)
        )
    }
}

/** The [parse]d items of every day block in [document], on the house's own calendar and on the other organisers' alike. */
internal fun uraniaCalendarItems(
    document: Document,
    logger: KLogger,
    parse: (Element, LocalDate) -> ScrapedEvent?
): List<ScrapedEvent> =
    document.select("div.c-event-calendar_day[data-day]").flatMap { day ->
        val date = parseDayToken(day.attr("data-day"))
        if (date == null) {
            logger.warn { "Urania day token '${day.attr("data-day")}' is not a date, skipping its events" }
            emptyList()
        } else {
            day.select("div.c-event-calendar-item").mapSkippingFailures(logger, "Urania calendar item") { item -> parse(item, date) }
        }
    }

/** An item's start, `19:30 Uhr`. */
internal fun uraniaClock(item: Element): LocalTime? = parseTime(item.textAt(".c-event-calendar-item_time")?.substringBefore(CLOCK_SUFFIX)?.trim())

/**
 * The full date from a `data-day` token (`"03-do-09-2026"`): day, weekday abbreviation, month,
 * year. `null` when the token is not one, so a markup change drops the day rather than minting
 * events on a wrong date.
 */
private fun parseDayToken(token: String): LocalDate? {
    val match = DAY_TOKEN.find(token.trim()) ?: return null
    val (day, month, year) = match.destructured
    return runCatching { LocalDate.of(year.toInt(), month.toInt(), day.toInt()) }.getOrNull()
}

/**
 * The programme strand and the format as one subtitle (`"bzw.:BEZIEHUNGSWESEN ·
 * Podiumsgespräch"`). The strand is the series a talk belongs to, the format what kind of
 * evening it is; neither is a musical genre, so neither is stored as one. Either may be absent.
 */
internal fun uraniaSubtitle(
    series: String?,
    format: String?
): String? =
    listOfNotNull(series?.takeIf { it.isNotBlank() }, format?.takeIf { it.isNotBlank() })
        .joinToString(SUBTITLE_SEPARATOR)
        .takeIf { it.isNotBlank() }

/** `"03-do-09-2026"` — day, weekday abbreviation, month, year. */
private val DAY_TOKEN = Regex("""^(\d{1,2})-[a-zäöü]+-(\d{1,2})-(\d{4})$""", RegexOption.IGNORE_CASE)

/** Separates the strand from the format in the assembled subtitle. */
private const val SUBTITLE_SEPARATOR = " · "

/** The trailing `Uhr` the venue appends to its start time. */
private const val CLOCK_SUFFIX = "Uhr"
