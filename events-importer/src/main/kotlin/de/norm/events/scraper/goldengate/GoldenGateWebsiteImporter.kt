package de.norm.events.scraper.goldengate

import de.norm.events.scraper.AbstractSinglePageWebsiteImporter
import de.norm.events.scraper.AcceptedLimitation
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.LimitedAspect
import de.norm.events.scraper.VenueLimitations
import org.springframework.stereotype.Component

/**
 * Website importer for Golden Gate Berlin's Elementor-built WordPress homepage.
 *
 * Only the current Thursday–Saturday block is announced, inline on the homepage — three nights,
 * each a date line, a title and a DJ roster. No per-event pages, no `event` post type in the
 * REST API (only stock types), no structured data, so the single rendered page is the source:
 * [HtmlFetcher] fetches it conditionally, [GoldenGateOverviewPageScraper] parses the nights.
 *
 * Past nights stay on the page until the block rolls over and are dropped centrally at
 * persistence by [EventUpsertService][de.norm.events.importing.EventUpsertService], so a run late
 * in the week legitimately stores fewer events than the page shows — as few as one.
 *
 * Between two blocks the source can hold no future night for days. That is not a
 * `KNOWN_QUIET_SOURCES` entry: `ej-source-quiet` waits 30 days, and an entry would hide a venue
 * that really stopped (#1901, #2329).
 *
 * @see GoldenGateOverviewPageScraper for the HTML parsing logic.
 * @see <a href="https://goldengate-berlin.de/">Golden Gate Berlin</a>
 */
@Component
class GoldenGateWebsiteImporter(
    htmlFetcher: HtmlFetcher
) : AbstractSinglePageWebsiteImporter(htmlFetcher, "Golden Gate", GoldenGateOverviewPageScraper()::scrape) {
    override val eventSource: EventSource = EventSource.GOLDEN_GATE
}

val GOLDEN_GATE_LIMITATIONS =
    VenueLimitations(
        EventSource.GOLDEN_GATE,
        AcceptedLimitation(
            LimitedAspect.EVENT_TYPE,
            "the club emits no category at all and programmes nothing but DJ nights, so the type is fixed rather than inferred",
            verified = "2026-11-25"
        ),
        AcceptedLimitation(
            LimitedAspect.PER_EVENT_PAGE,
            "there is no custom `event` post type in the WordPress REST API and no structured data; the single rendered page is the source",
            verified = "2026-08-25"
        ),
        AcceptedLimitation(LimitedAspect.PRICE, "the club sells at the door and prints no figure on its programme", verified = "2026-09-30"),
        AcceptedLimitation(LimitedAspect.PROMOTERS, "the venue presents every night itself", verified = "2026-10-13"),
        AcceptedLimitation(LimitedAspect.TICKET_URL, "the programme page is one block per night with no ticket link", verified = "2026-10-22"),
        AcceptedLimitation(LimitedAspect.IMAGE, "the programme page carries no flyer", verified = "2026-10-22"),
        AcceptedLimitation(LimitedAspect.DESCRIPTION, "the programme page carries no text beyond the date, the title and the DJs", verified = "2026-10-22"),
        AcceptedLimitation(LimitedAspect.DOORS_TIME, "the page prints one time per night (23:59) and no doors", verified = "2026-11-25"),
        houseGenre = "Techno, House"
    )
