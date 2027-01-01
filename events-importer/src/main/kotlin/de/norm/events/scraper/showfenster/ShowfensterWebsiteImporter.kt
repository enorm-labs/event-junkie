package de.norm.events.scraper.showfenster

import de.norm.events.common.BERLIN
import de.norm.events.event.EventType
import de.norm.events.scraper.AcceptedLimitation
import de.norm.events.scraper.ApiClient
import de.norm.events.scraper.EventImporter
import de.norm.events.scraper.EventPageReader
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.HtmlImport
import de.norm.events.scraper.HtmlImportPipeline
import de.norm.events.scraper.ImportResult
import de.norm.events.scraper.LimitedAspect
import de.norm.events.scraper.LogFields
import de.norm.events.scraper.ReadEach
import de.norm.events.scraper.SCRAPER_JSON
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.ScrapedField
import de.norm.events.scraper.VenueLimitations
import de.norm.events.scraper.WixEventsCalendar
import de.norm.events.scraper.WixEventsWarmupData
import de.norm.events.scraper.parseWixSchedule
import de.norm.events.scraper.readTreeOrNull
import de.norm.events.scraper.stringOrNull
import de.norm.events.scraper.wixCalendarOf
import io.github.oshai.kotlinlogging.KotlinLogging
import io.github.oshai.kotlinlogging.Level
import kotlinx.coroutines.CancellationException
import org.jsoup.nodes.Document
import org.springframework.stereotype.Component
import tools.jackson.databind.JsonNode
import java.time.Clock
import java.time.LocalDate
import java.time.YearMonth

/**
 * Website importer for Showfenster Theater, a Wix site whose calendar page carries one month in its warmup JSON.
 *
 * The page's payload ends about the 15th of the next month, and says `hasMore: false` all the same (#7861). The later
 * months come from the endpoint the calendar calls when a visitor picks one ([WixEventsCalendar]), one request per month,
 * until [QUIET_MONTHS] in a row add no night. The home page's list widget is no way round it: it stops at 20 nights. A month
 * that fails ends the walk, and the run is incomplete, so the stale cleanup leaves the nights it did not reach.
 *
 * An upcoming concert's own Wix page is read too, because its full text can name the players where the calendar's title
 * names a work (#5238). A page that fails keeps the stored lineup. The Eventfrog page is another site and is not fetched.
 *
 * @see ShowfensterOverviewPageScraper for the calendar.
 * @see ShowfensterEventPageScraper for a concert's page.
 */
@Component
class ShowfensterWebsiteImporter(
    htmlFetcher: HtmlFetcher,
    private val apiClient: ApiClient,
    /** For the past-night cutoff on concert pages; override in tests. */
    private val clock: Clock = Clock.system(BERLIN)
) : EventImporter {
    private val logger = KotlinLogging.logger {}
    private val pipeline = HtmlImportPipeline(htmlFetcher, logger)
    private val calendarScraper = ShowfensterOverviewPageScraper()

    override val eventSource: EventSource = EventSource.SHOWFENSTER
    override val listsWholeProgramme: Boolean = true
    override val fetchesBeyondEntryPage: Boolean = true

    override suspend fun importEvents(
        url: String,
        etag: String?,
        lastModified: String?
    ): ImportResult =
        pipeline.run(
            HtmlImport(
                entry = HtmlImport.Entry.Conditional(),
                readListing = ::readListing,
                listedLine = { count -> "Scraped $count event(s) from Showfenster Theater" },
                eventPages =
                    HtmlImport.EventPages.Enrich(
                        reader = EventPageReader.enriching(ShowfensterEventPageScraper()::enrich),
                        hasEventPage = ::isUpcomingConcert,
                        owns = setOf(ScrapedField.ARTISTS)
                    )
            ),
            url,
            etag,
            lastModified
        )

    private fun isUpcomingConcert(event: ScrapedEvent): Boolean = event.eventType == EventType.CONCERT.name && !event.eventDate.isBefore(LocalDate.now(clock))

    private suspend fun readListing(
        document: Document,
        url: String
    ): HtmlImport.Listing {
        val widget =
            WixEventsWarmupData.eventsWidget(document, eventSource)
                ?: return HtmlImport.Listing(emptyList(), complete = false)
        val listed = WixEventsWarmupData.eventsOf(widget)?.toList().orEmpty()
        val calendar = wixCalendarOf(widget)
        if (calendar == null) {
            logger.warn { "Showfenster calendar page names no month, component or visitor token; later months were not read" }
            return HtmlImport.Listing(calendarScraper.scrapeEvents(listed, url), complete = false)
        }
        val later = readLaterMonths(calendar, url, listed)
        return HtmlImport.Listing(calendarScraper.scrapeEvents(listed + later.items, url), later.complete)
    }

    /** The events of the months after the page's own that [listed] does not hold. Neighbouring months overlap by about two weeks each way. */
    private suspend fun readLaterMonths(
        calendar: WixEventsCalendar,
        url: String,
        listed: List<JsonNode>
    ): ReadEach<JsonNode> {
        val seen = listed.mapNotNullTo(mutableSetOf()) { it.stringOrNull("id") }
        val later = mutableListOf<JsonNode>()
        var quiet = 0
        for (offset in 1L..MAX_MONTHS) {
            val events = readMonth(calendar, url, calendar.month.plusMonths(offset)) ?: return ReadEach(later, complete = false)
            val added = events.filter { event -> event.stringOrNull("id")?.let(seen::add) == true }
            later += added
            quiet = if (added.isEmpty()) quiet + 1 else 0
            if (quiet == QUIET_MONTHS) return ReadEach(later, complete = true)
        }
        logger.warn { "Showfenster calendar hit the $MAX_MONTHS-month cap before the programme ended; later months were not read" }
        return ReadEach(later, complete = false)
    }

    /** One month's events, or null with a warning when the request fails or the answer is not that month. */
    @Suppress("TooGenericExceptionCaught") // Intentional: a failed month must not cost the ones already read
    private suspend fun readMonth(
        calendar: WixEventsCalendar,
        url: String,
        month: YearMonth
    ): List<JsonNode>? {
        val monthUrl = calendar.monthUrl(url, month)
        val body =
            try {
                apiClient.fetchJson(monthUrl, calendar.token)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logger.at(Level.WARN) {
                    message = "Failed to fetch Showfenster's calendar for $month; later months were not read"
                    cause = e
                    payload = mapOf(LogFields.URL to monthUrl)
                }
                return null
            }
        val events =
            SCRAPER_JSON
                .readTreeOrNull(body, logger) { "Failed to parse Showfenster's calendar for $month" }
                ?.path("events")
                ?.takeIf { it.isArray }
                ?.toList()
        if (events == null || events.any { endsBefore(it, month.minusMonths(1)) }) {
            logger.warn { "Showfenster's calendar endpoint did not answer with $month; later months were not read" }
            return null
        }
        return events
    }

    /** Wix answers an unread `referenceDate` with the current month, which would pass for a month that adds nothing. */
    private fun endsBefore(
        event: JsonNode,
        month: YearMonth
    ): Boolean {
        val schedule = parseWixSchedule(event.path("scheduling").path("config"))
        return (schedule.endDate ?: schedule.date)?.isBefore(month.atDay(1)) == true
    }

    private companion object {
        /** Two, so that a summer break of a month does not end the walk. */
        const val QUIET_MONTHS = 2

        /** A runaway guard: the venue plans about five months ahead. */
        const val MAX_MONTHS = 12
    }
}

val SHOWFENSTER_LIMITATIONS =
    VenueLimitations(
        EventSource.SHOWFENSTER,
        AcceptedLimitation(LimitedAspect.SUBTITLE, "the calendar gives each event a title and one short text", verified = "2026-10-08"),
        AcceptedLimitation(
            LimitedAspect.PRICE,
            "a night sold on Eventfrog prints its price there, and the calendar text names one only for some nights",
            verified = "2027-01-01"
        ),
        AcceptedLimitation(LimitedAspect.DOORS_TIME, "the calendar gives a start and an end time, no doors time", verified = "2026-10-08"),
        AcceptedLimitation(
            LimitedAspect.ARTISTS,
            "a concert bills the players its page lists under 'Es spielen', else its title's act, as comedy and shows do; " +
                "a reading bills a duo by surnames, and the house's formats, quizzes and the open stage name none",
            verified = "2026-11-27"
        ),
        AcceptedLimitation(LimitedAspect.GENRE, "only a concert's category names a style; comedy, readings and shows carry none", verified = "2026-10-13"),
        AcceptedLimitation(LimitedAspect.PROMOTERS, "the venue presents every night itself", verified = "2026-10-13")
    )
