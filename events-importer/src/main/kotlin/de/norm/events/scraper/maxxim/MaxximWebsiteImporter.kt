package de.norm.events.scraper.maxxim

import de.norm.events.scraper.AbstractSinglePageWebsiteImporter
import de.norm.events.scraper.AcceptedLimitation
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.LimitedAspect
import de.norm.events.scraper.VenueLimitations
import org.springframework.stereotype.Component

/**
 * Website importer for MAXXIM's Wix Events programme.
 *
 * The whole programme — prices and sold-out flags included — is in the `wix-warmup-data`
 * payload of the single `/partys` page, so one HTTP request per cycle: [HtmlFetcher] fetches
 * `/partys` conditionally (Wix serves a weak `ETag`), [MaxximOverviewPageScraper] parses the
 * embedded JSON. No `/event-details/<slug>` page is fetched — unlike Loge, whose price appears
 * only there.
 *
 * The widget ships the upcoming window only (~18 nights) and reports `hasMore: true`; the rest
 * needs the authenticated widget API, whose `_api/wix-one-events-server/…` paths 404 for an
 * anonymous client. The 1,700-entry `event-pages-sitemap.xml` is overwhelmingly the archive, so
 * not crawled as a workaround — a small imported count is the venue's window, not a truncated import.
 *
 * @see MaxximOverviewPageScraper for the parsing logic.
 * @see <a href="https://www.maxxim-berlin.de/partys">MAXXIM programme</a>
 */
@Component
class MaxximWebsiteImporter(
    htmlFetcher: HtmlFetcher
) : AbstractSinglePageWebsiteImporter(htmlFetcher, "MAXXIM", MaxximOverviewPageScraper()::scrape) {
    override val eventSource: EventSource = EventSource.MAXXIM
}

val MAXXIM_LIMITATIONS =
    VenueLimitations(
        EventSource.MAXXIM,
        AcceptedLimitation(LimitedAspect.EVENT_TYPE, "the club publishes no categories; every night is a DJ dance party", verified = "2026-09-30"),
        AcceptedLimitation(LimitedAspect.PROMOTERS, "the venue presents every night itself", verified = "2026-10-13"),
        AcceptedLimitation(
            LimitedAspect.PRICE,
            "a night the club does not ticket shows no figure; a ticketed night's price is the Wix checkout total",
            verified = "2026-12-11"
        ),
        AcceptedLimitation(
            LimitedAspect.TICKET_URL,
            "the site sells tickets in a Wix in-page checkout with no link of its own (the shape `A_TRANE` uses)",
            verified = "2026-10-22"
        ),
        AcceptedLimitation(
            LimitedAspect.ARTISTS,
            "only a name the prose prefixes `DJ` or `DJane` is billed, not a partner or host named without it",
            verified = "2026-11-10"
        ),
        houseGenre = "Disco, Charts"
    )
