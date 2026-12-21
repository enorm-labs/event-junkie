package de.norm.events.scraper.theplayce

import de.norm.events.common.BERLIN
import de.norm.events.scraper.AcceptedLimitation
import de.norm.events.scraper.EventImporter
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.ImportResult
import de.norm.events.scraper.LimitedAspect
import de.norm.events.scraper.VenueLimitations
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.stereotype.Component
import java.time.Clock

/**
 * Website importer for The Playce, from the events page of potsdamerplatz.de. The page is the calendar of the whole quarter,
 * so [ThePlayceEventsPageScraper] keeps only the entries in this building. The musicals at the BlueMax Theater next door
 * come from that theatre's own page.
 *
 * Two entries are weekly nights without dates, which [ThePlayceEntry] expands over a rolling horizon. The page is fetched
 * without validators, because a 304 would freeze that horizon.
 *
 * The Christmas market in the building is entered by hand, as every Christmas market is (EVENT_SCOPE.md §3.7).
 */
@Component
class ThePlayceWebsiteImporter(
    private val htmlFetcher: HtmlFetcher,
    /** Clock anchoring the rolling occurrence horizon; override in tests. */
    private val clock: Clock = Clock.system(BERLIN)
) : EventImporter {
    private val logger = KotlinLogging.logger {}

    override val eventSource: EventSource = EventSource.THE_PLAYCE

    private val scraper = ThePlayceEventsPageScraper()

    override suspend fun importEvents(
        url: String,
        etag: String?,
        lastModified: String?
    ): ImportResult {
        val entries = scraper.scrape(htmlFetcher.fetchDocument(url))
        val events = entries.flatMap { it.toScrapedEvents(clock, url) }
        logger.info { "Generated ${events.size} event(s) at The Playce from ${entries.size} calendar entries" }
        return ImportResult.Success(events = events, etag = null, lastModified = null)
    }
}

val THE_PLAYCE_LIMITATIONS =
    VenueLimitations(
        EventSource.THE_PLAYCE,
        AcceptedLimitation(
            LimitedAspect.EVENT_DATE,
            "the weekly nights carry only a weekday, so occurrences are generated from the weekly schedule",
            verified = "2026-12-21"
        ),
        AcceptedLimitation(LimitedAspect.CANCELLATION, "the calendar announces no skipped week and no holiday hours", verified = "2026-12-21"),
        AcceptedLimitation(LimitedAspect.DOORS_TIME, "an entry gives one start time", verified = "2026-12-21"),
        AcceptedLimitation(LimitedAspect.PRICE, "an entry names no price, and only a tag says that it is free", verified = "2026-12-21"),
        AcceptedLimitation(LimitedAspect.TICKET_URL, "the events need no ticket", verified = "2026-12-21"),
        AcceptedLimitation(LimitedAspect.ARTISTS, "a guest is named only in the prose of an entry", verified = "2026-12-21"),
        AcceptedLimitation(LimitedAspect.GENRE, "an entry names no musical style of its own", verified = "2026-12-21"),
        AcceptedLimitation(LimitedAspect.PROMOTERS, "the quarter and its bar present the events themselves", verified = "2026-12-21")
    )
