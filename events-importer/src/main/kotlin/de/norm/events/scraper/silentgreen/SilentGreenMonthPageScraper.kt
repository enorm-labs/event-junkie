package de.norm.events.scraper.silentgreen

import de.norm.events.scraper.EventSource
import de.norm.events.scraper.H_MM_CLOCK
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.attrAt
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.cleanEventTitle
import de.norm.events.scraper.endOn
import de.norm.events.scraper.hrefAt
import de.norm.events.scraper.mapSkippingFailures
import de.norm.events.scraper.parseEventStatus
import de.norm.events.scraper.parseGermanMonthAbbreviation
import de.norm.events.scraper.parseNumericDate
import de.norm.events.scraper.parseTime
import de.norm.events.scraper.resolveUrl
import de.norm.events.scraper.textAt
import de.norm.events.scraper.textLinesAt
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.net.URI
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth

/**
 * Pure HTML parser for one month of silent green's TYPO3 (`tx_news`) calendar (`/programm`,
 * `/programm/<yyyy>/<m>`): `.eventList-day` blocks of `.eventList-event` rows, a run appearing
 * once per open day (the August page holds 53 rows for 19 events, 23 of them one exhibition).
 * Every row is emitted as its own dated event; [SilentGreenWebsiteImporter] fetches each detail
 * page once and folds an exhibition's days into one run (ADR-029, #337), while a festival's days
 * keep their own lineups. The rendered date is year-less (`"Sa 01.08."`); the `.current-month`
 * heading (`"August 2026"`) supplies the year, and an unreadable heading yields nothing rather
 * than a guess. The calendar shows no price and the venue no genre; doors, poster, blurb and a
 * blurb's `Tickets:` price are on the detail page ([SilentGreenEventDetails]).
 *
 * @see SilentGreenWebsiteImporter for the HTTP fetch orchestrator.
 * @see <a href="https://www.silent-green.net/programm">silent green calendar</a>
 */
class SilentGreenMonthPageScraper {
    private val logger = KotlinLogging.logger {}

    /**
     * Parses every listed day of one month page.
     *
     * @param baseUrl the URL the page was fetched from, for the relative detail links.
     * @return one [ScrapedEvent] per row, in page order; empty for a month with no programme,
     * which is how [SilentGreenWebsiteImporter] knows to stop.
     */
    fun scrape(
        document: Document,
        baseUrl: String
    ): List<ScrapedEvent> {
        val month = parseMonthHeading(document)
        if (month == null) {
            logger.warn { "silent green month page $baseUrl has no readable month heading, skipping it" }
            return emptyList()
        }

        val rows = document.select(EVENT_ROW_SELECTOR)
        logger.info { "Found ${rows.size} calendar row(s) for $month on $baseUrl" }

        val pagesOnSeveralDays =
            rows
                .mapNotNull { it.attrAt("$TITLE_SELECTOR a", "href")?.substringBefore('?') }
                .groupingBy { it }
                .eachCount()
                .filterValues { it > 1 }
                .keys
        return rows.mapSkippingFailures(logger, "silent green calendar row on $baseUrl") { row ->
            parseRow(row, month, baseUrl, pagesOnSeveralDays)
        }
    }

    /**
     * Parses one `.eventList-event` row, or `null` when the detail link, title or date is missing.
     * The raw title is read twice: [parseEventStatus] and the sold-out check need the annotations
     * (`"… – ausverkauft"`), [cleanEventTitle] removes them from what is stored.
     */
    private fun parseRow(
        row: Element,
        month: YearMonth,
        baseUrl: String,
        pagesOnSeveralDays: Set<String>
    ): ScrapedEvent? {
        val detailHref = row.attrAt("$TITLE_SELECTOR a", "href")
        if (detailHref == null) {
            logger.warn { "Calendar row has no detail link, skipping" }
            return null
        }
        // The href carries the calendar's tx_news day/month/year and cHash parameters; the bare path
        // serves the same page and is the run's identity, so the query is dropped.
        val sourceUrl = resolveUrl(baseUrl, detailHref.substringBefore('?'))

        val rawTitle = row.textAt("$TITLE_SELECTOR h3")
        if (rawTitle.isNullOrBlank()) {
            logger.warn { "Calendar row for $sourceUrl has no title, skipping" }
            return null
        }

        val eventDate = parseRowDate(row, month)
        if (eventDate == null) {
            logger.warn { "Could not parse date for '$rawTitle' on $sourceUrl, skipping" }
            return null
        }

        val title = cleanEventTitle(rawTitle).text
        val categories = row.textAt(".eventList-event-cat")
        if (isSilentGreenTour(categories, title)) {
            logger.info { "Skipping silent green guided tour '$title' on $sourceUrl: out of scope" }
            return null
        }
        if (isSilentGreenConference(categories, title, row.textAt("$TITLE_SELECTOR p"))) {
            logger.info { "Skipping silent green conference '$title' on $sourceUrl: out of scope" }
            return null
        }
        val eventType = silentGreenEventType(categories, title, onSeveralDays = detailHref.substringBefore('?') in pagesOnSeveralDays)
        val subLine =
            row
                .textAt("$TITLE_SELECTOR p")
                ?.replace(NON_BREAKING_SPACE, ' ')
                ?.blankToNull()

        // The calendar's start time is the show's own start ("Beginn"); doors are on the detail page.
        val startTime = parseTime(row.textAt(".eventList-event-starttime"))
        val endTime = parseRowEndTime(row)
        return ScrapedEvent(
            title = title,
            subtitle = silentGreenSubtitle(subLine),
            eventType = eventType,
            eventDate = eventDate,
            startTime = startTime,
            endDate = endTime?.let { endOn(eventDate, startTime, it) },
            endTime = endTime,
            room = row.textAt(".eventList-event-location"),
            sourceUrl = sourceUrl,
            // The date joins the slug because one detail URL serves every day of a run.
            sourceId = "${EventSource.SILENT_GREEN.sourceIdPrefix}$eventDate-${silentGreenDetailSlug(sourceUrl)}",
            ticketUrl = row.hrefAt(".eventList-event-ticket a"),
            soldOut = rawTitle.contains(SOLD_OUT_MARKER, ignoreCase = true),
            status = parseEventStatus(rawTitle),
            artists = silentGreenArtists(title, eventType, subLine, subLines(row)),
            promoters = silentGreenPresenters(subLine)
        )
    }

    /** The sub-line's `<br>` lines, which a festival's night bills its acts on, one line per work. */
    private fun subLines(row: Element): List<String> =
        row
            .textLinesAt("$TITLE_SELECTOR p")
            .map { it.replace(NON_BREAKING_SPACE, ' ').trim() }
            .filter { it.isNotBlank() }

    /** The `HH:mm` of the row's `.eventList-event-endtime` cell (`"-19:00"`), behind its dash; `null` without one. */
    private fun parseRowEndTime(row: Element): LocalTime? = row.textAt(".eventList-event-endtime")?.let { H_MM_CLOCK.find(it)?.value }?.let(::parseTime)

    /**
     * The row's date from the day and month it renders (`"Sa 01.08."`) and the page's year.
     */
    private fun parseRowDate(
        row: Element,
        month: YearMonth
    ): LocalDate? = row.textAt(".eventList-event-date")?.let { parseNumericDate(it, month.year) }

    /**
     * The month from the calendar heading (`"August 2026"`), matched on its first three letters via
     * [parseGermanMonthAbbreviation]; `"Mär"` is a spelling that table accepts.
     */
    private fun parseMonthHeading(document: Document): YearMonth? {
        val heading = document.textAt(MONTH_HEADING_SELECTOR)?.split(' ').orEmpty()
        val month = parseGermanMonthAbbreviation(heading.firstOrNull()?.take(GERMAN_MONTH_PREFIX))
        val year = heading.getOrNull(1)?.toIntOrNull()
        if (month == null || year == null) return null
        return runCatching { YearMonth.of(year, month) }.getOrNull()
    }

    private companion object {
        /** One calendar row, scoped to a day block so nothing else on the page can match. */
        const val EVENT_ROW_SELECTOR = ".eventList-day .eventList-event"

        /** The row's title block: the detail link, the `<h3>` billing, and the sub-line under it. */
        const val TITLE_SELECTOR = ".eventList-event-title"

        /** The month switcher's current entry, e.g. "August 2026". */
        const val MONTH_HEADING_SELECTOR = "#calendar-timeline .current-month"

        /** Letters of a German month name that identify it — see [parseMonthHeading]. */
        const val GERMAN_MONTH_PREFIX = 3

        /** The venue's sold-out annotation, appended to the title ("HTRK + Loraine James – ausverkauft"). */
        const val SOLD_OUT_MARKER = "ausverkauft"

        /** Jsoup renders the sub-line's trailing `&nbsp;` as this; it is padding, not text. */
        const val NON_BREAKING_SPACE = '\u00A0'
    }
}

/** The `<slug>` of a `/programm/detail/<slug>` URL, which is a run's identity across its days. */
internal fun silentGreenDetailSlug(url: String): String = URI(url).path.trimEnd('/').substringAfterLast('/')
