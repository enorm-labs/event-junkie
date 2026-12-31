package de.norm.events.scraper.pirates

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
 * Website importer for Pirates Berlin: the `/pirates-for-you/` page alone. Its `Sonderevents` block lists the dated
 * parties, and its weekly blocks describe the Hey Friday and Pirates Schlager nights, which carry no date and are
 * expanded week by week. The page is fetched unconditionally, because a 304 would freeze that rolling window
 * (ADR-007, derived occurrences).
 *
 * @see PiratesOverviewPageScraper for the rows.
 * @see <a href="https://piratesberlin.com/pirates-for-you/">Pirates Berlin programme</a>
 */
@Component
class PiratesWebsiteImporter(
    private val htmlFetcher: HtmlFetcher,
    /** Anchors the weekly nights' window. Defaults to the system clock; override in tests. */
    clock: Clock = Clock.system(BERLIN)
) : EventImporter {
    private val logger = KotlinLogging.logger {}
    private val scraper = PiratesOverviewPageScraper(clock)

    override val eventSource: EventSource = EventSource.PIRATES
    override val listsWholeProgramme: Boolean = true

    override suspend fun importEvents(
        url: String,
        etag: String?,
        lastModified: String?
    ): ImportResult {
        val events = scraper.scrape(htmlFetcher.fetchDocument(url), url)
        logger.info { "Scraped ${events.size} Pirates Berlin event(s)" }
        return ImportResult.Success(events = events, etag = null, lastModified = null)
    }
}

val PIRATES_LIMITATIONS =
    VenueLimitations(
        EventSource.PIRATES,
        AcceptedLimitation(
            LimitedAspect.EVENT_DATE,
            "the weekly Friday and Saturday nights carry only a weekday, so their dates are generated from the weekly schedule",
            verified = "2026-12-30"
        ),
        AcceptedLimitation(LimitedAspect.CANCELLATION, "the weekly schedule announces no skipped week or holiday closure", verified = "2026-12-30"),
        AcceptedLimitation(
            LimitedAspect.PER_EVENT_PAGE,
            "the nights are anchors on one page; only New Year's Eve has a page of its own",
            verified = "2026-12-30"
        ),
        AcceptedLimitation(LimitedAspect.END_TIME, "the page prints a start and no end", verified = "2026-12-30"),
        AcceptedLimitation(LimitedAspect.ARTISTS, "most nights bill no act, and the DJs are never named", verified = "2026-12-30"),
        AcceptedLimitation(LimitedAspect.TICKET_URL, "most nights sell at the door only", verified = "2026-12-30"),
        AcceptedLimitation(LimitedAspect.PRICE_PRESALE, "a presale price is printed only for a night sold through a ticket shop", verified = "2026-12-30"),
        AcceptedLimitation(LimitedAspect.PROMOTERS, "the club runs its own nights", verified = "2026-12-30"),
        AcceptedLimitation(
            LimitedAspect.GENRE,
            "the page describes each floor's music in words, which give derived genre tags and no genre text",
            verified = "2026-12-31"
        )
    )
