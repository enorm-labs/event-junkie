package de.norm.events.scraper.amt

import de.norm.events.scraper.AbstractMonthPagesWebsiteImporter
import de.norm.events.scraper.AcceptedLimitation
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.LimitedAspect
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.VenueLimitations
import org.jsoup.nodes.Document
import org.springframework.stereotype.Component

/**
 * Website importer for AMT Club Berlin — a Webflow techno club whose `/events` entry page
 * carries no events server-side (a Finsweet CMS-nest list injects them client-side). The entry
 * page links to per-month `/month/<name>` pages, each fully server-rendered; this importer
 * discovers those links, fetches each, and parses its events via [AmtOverviewPageScraper]. Each
 * night's own page adds its prose, its poster and, on the few nights whose prose states one, a
 * start time ([addAmtEventPageFields]).
 *
 * Conditional requests are intentionally **not** used: the entry-page ETag changes only when a
 * month is added, not when a night is edited within one, so relying on it would miss mid-month
 * edits. Every run re-fetches entry and month pages and relies on idempotent `sourceId` upserts
 * — [ImportResult.Success][de.norm.events.scraper.ImportResult.Success] with `null` cache headers (no `NotModified` path). Past-dated nights
 * left on the current-month page are dropped centrally at persistence (`EventUpsertService`).
 *
 * The venue leaves gaps: from September 2026 it stopped filling its own months for a while and
 * announced its nights on Resident Advisor only (#1677), then posted October again (#2712). A
 * zero here is the venue first, the parser second — check the entry page's `/month/` links.
 *
 * @see AmtOverviewPageScraper for the per-month parsing.
 * @see <a href="https://www.club-amt.berlin/events">AMT events page</a>
 */
@Component
class AmtWebsiteImporter(
    htmlFetcher: HtmlFetcher
) : AbstractMonthPagesWebsiteImporter(htmlFetcher, "AMT", MONTH_LINK_SELECTOR, AmtOverviewPageScraper()::scrape) {
    override val eventSource: EventSource = EventSource.AMT
    override val enrichFromEventPage: (ScrapedEvent, Document) -> ScrapedEvent? = ::addAmtEventPageFields

    // A night without its own page is listed on the month page only.
    override fun hasEventPage(event: ScrapedEvent): Boolean = "/event/" in event.sourceUrl

    private companion object {
        /** The entry page's `/month/<name>` links, one per published month. */
        const val MONTH_LINK_SELECTOR = "a[href^=\"/month/\"]"
    }
}

val AMT_LIMITATIONS =
    VenueLimitations(
        EventSource.AMT,
        AcceptedLimitation(
            LimitedAspect.ARTISTS,
            "a DJ line without `/` separates names with spaces only, so it cannot be split apart reliably",
            verified = "2026-11-11"
        ),
        AcceptedLimitation(
            LimitedAspect.START_TIME,
            "most nights print no time, and a few state `Start:` or a running order in the event page prose",
            verified = "2026-11-13"
        ),
        AcceptedLimitation(LimitedAspect.DOORS_TIME, "the month and event pages print a date but no clock time", verified = "2026-10-08"),
        AcceptedLimitation(LimitedAspect.GENRE, "the event pages name no style", verified = "2026-10-13"),
        AcceptedLimitation(LimitedAspect.PRICE, "the event pages print no price", verified = "2026-12-07"),
        AcceptedLimitation(
            LimitedAspect.IMAGE,
            "a night without a poster leaves the event template's image field empty",
            verified = "2026-11-17"
        ),
        AcceptedLimitation(LimitedAspect.PROMOTERS, "the venue presents every night itself", verified = "2026-10-13")
    )
