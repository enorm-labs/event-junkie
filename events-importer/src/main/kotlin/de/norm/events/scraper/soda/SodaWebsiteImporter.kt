package de.norm.events.scraper.soda

import de.norm.events.common.BERLIN
import de.norm.events.scraper.AbstractTwoPageWebsiteImporter
import de.norm.events.scraper.AcceptedLimitation
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.LimitedAspect
import de.norm.events.scraper.VenueLimitations
import org.springframework.stereotype.Component
import java.time.Clock

/**
 * Website importer for Soda Club Berlin's "disco2app" event listing.
 *
 * A discotheque in the Kulturbrauerei whose CMS exposes no JSON feed, so two HTML pages:
 * 1. [HtmlFetcher] fetches `/events` conditionally (ETag / Last-Modified).
 * 2. [SodaOverviewPageScraper] parses the `.event-snippet` cards — discovery list plus a
 * complete-enough fallback event (title, weekday-inferred date, flyer, ticket link).
 * 3. Each detail page via [SodaDetailPageScraper] — the primary source: schema.org `MusicEvent`
 * JSON-LD (exact date, start time, status, the shop's online price) plus description and
 * admission price from the markup. A night the page places in the Kesselhaus or the Maschinenhaus is dropped
 * ([SodaDetailPageScraper.isOutOfScope]): that house's importer owns it (#7541).
 *
 * @see SodaOverviewPageScraper for overview parsing (discovery, year-less date fallback).
 * @see SodaDetailPageScraper for detail parsing (date, time, prices, description, status).
 * @see <a href="https://www.soda-berlin.de/events">Soda Club Berlin</a>
 */
@Component
class SodaWebsiteImporter(
    htmlFetcher: HtmlFetcher,
    /** Clock for the overview scraper's weekday-based year inference; override in tests. */
    clock: Clock = Clock.system(BERLIN)
) : AbstractTwoPageWebsiteImporter(
        htmlFetcher,
        SodaOverviewPageScraper(clock)::scrape,
        SodaDetailPageScraper()::scrape,
        SodaDetailPageScraper()::isOutOfScope
    ) {
    override val eventSource: EventSource = EventSource.SODA
    override val listsWholeProgramme: Boolean = true
}

val SODA_LIMITATIONS =
    VenueLimitations(
        EventSource.SODA,
        AcceptedLimitation(LimitedAspect.DOORS_TIME, "the Einlass info box states an age limit, not a doors time", verified = "2026-12-13"),
        AcceptedLimitation(LimitedAspect.PROMOTERS, "the JSON-LD `organizer` is the venue itself on every night", verified = "2026-09-30"),
        houseGenre = "Charts, R&B"
    )
