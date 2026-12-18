package de.norm.events.scraper.derweissehase

import de.norm.events.scraper.AbstractSinglePageWebsiteImporter
import de.norm.events.scraper.AcceptedLimitation
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.FetchResult
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.LimitedAspect
import de.norm.events.scraper.VenueLimitations
import org.springframework.stereotype.Component

/**
 * Website importer for Der Weiße Hase's Contao event listing.
 *
 * The whole upcoming programme renders on `/events` — one server-rendered block per night with
 * date, start time and full DJ roster inline. No per-event page (the listing links out to
 * Resident Advisor), no pagination, no JSON or JSON-LD to prefer: the page's only `ld+json`
 * graph declares the flyer images and nothing else. Past nights move to `/events-archiv`, not
 * imported. One request per cycle: [HtmlFetcher] fetches `/events` conditionally (ETag /
 * Last-Modified), [DerWeisseHaseOverviewPageScraper] parses every night.
 *
 * The server sends `Cache-Control: no-store` and neither validator header, so the conditional
 * request never saves a fetch. The [FetchResult.NotModified] branch stays — it costs nothing
 * and covers the server growing an `ETag` later.
 *
 * @see DerWeisseHaseOverviewPageScraper for the HTML parsing logic and the source's limitations.
 * @see <a href="https://derweissehase.club/events">Der Weiße Hase Berlin</a>
 */
@Component
class DerWeisseHaseWebsiteImporter(
    htmlFetcher: HtmlFetcher
) : AbstractSinglePageWebsiteImporter(htmlFetcher, "Der Weiße Hase", DerWeisseHaseOverviewPageScraper()::scrape) {
    override val eventSource: EventSource = EventSource.DER_WEISSE_HASE
    override val listsWholeProgramme: Boolean = true
}

val DER_WEISSE_HASE_LIMITATIONS =
    VenueLimitations(
        EventSource.DER_WEISSE_HASE,
        AcceptedLimitation(
            LimitedAspect.PRICE,
            "the club prints no unconditional figure; some nights carry a conditional entry line (`5€ until 1 AM`, `free entry until midnight*`), " +
                "stored as the price note",
            verified = "2026-12-05"
        ),
        AcceptedLimitation(LimitedAspect.GENRE, "the club publishes no genre; every night takes the club's Techno default", verified = "2026-09-26"),
        AcceptedLimitation(LimitedAspect.DOORS_TIME, "the club publishes no doors time", verified = "2026-12-16"),
        AcceptedLimitation(
            LimitedAspect.EVENT_TYPE,
            "the club states no category anywhere and programmes nothing but DJ nights, so the type is fixed rather than inferred",
            verified = "2026-12-14"
        ),
        AcceptedLimitation(LimitedAspect.PER_EVENT_PAGE, "the club sells through Resident Advisor and the listing links off-site", verified = "2026-08-25"),
        AcceptedLimitation(LimitedAspect.CANCELLATION, "a cancelled night is taken off the page rather than labelled", verified = "2026-09-30"),
        AcceptedLimitation(LimitedAspect.PROMOTERS, "the venue presents every night itself", verified = "2026-10-13"),
        AcceptedLimitation(
            LimitedAspect.ARTISTS,
            "the roster splits on commas and + only; a pair written A & B stays one act, as the club also writes & inside act names",
            verified = "2026-12-18"
        ),
        AcceptedLimitation(LimitedAspect.TICKET_URL, "a night whose Resident Advisor page is not up yet links a bare `#`", verified = "2026-12-10"),
        houseGenre = "Techno"
    )
