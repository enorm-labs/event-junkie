package de.norm.events.scraper.leopoldbloom

import de.norm.events.scraper.AbstractSinglePageWebsiteImporter
import de.norm.events.scraper.AcceptedLimitation
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.LimitedAspect
import de.norm.events.scraper.VenueLimitations
import org.springframework.stereotype.Component

/**
 * Website importer for Leopold Bloom, a hand-coded one-pager whose `Concerts` section lists the programme
 * ([LeopoldBloomOverviewPageScraper]). The server sends an `ETag` and a `Last-Modified`.
 *
 * Each night links to Eventim Light for its time and tickets. That shop is not read: it puts a bot behind a Queue-it wait room.
 *
 * @see <a href="https://leopoldbloom.berlin/">Leopold Bloom</a>
 */
@Component
class LeopoldBloomWebsiteImporter(
    htmlFetcher: HtmlFetcher
) : AbstractSinglePageWebsiteImporter(htmlFetcher, "Leopold Bloom", LeopoldBloomOverviewPageScraper()::scrape) {
    override val eventSource: EventSource = EventSource.LEOPOLD_BLOOM
    override val listsWholeProgramme: Boolean = true
}

val LEOPOLD_BLOOM_LIMITATIONS =
    VenueLimitations(
        EventSource.LEOPOLD_BLOOM,
        AcceptedLimitation(
            LimitedAspect.PER_EVENT_PAGE,
            "the nights have no page of their own on the venue's site, so each points at the start page",
            verified = "2026-12-29"
        ),
        AcceptedLimitation(LimitedAspect.START_TIME, "the programme list prints a date and no time", verified = "2026-12-29"),
        AcceptedLimitation(LimitedAspect.DOORS_TIME, "the programme list prints a date and no time", verified = "2026-12-29"),
        AcceptedLimitation(LimitedAspect.END_TIME, "the programme list prints a date and no time", verified = "2026-12-29"),
        AcceptedLimitation(LimitedAspect.DESCRIPTION, "a night is one line with the bill and at most a style", verified = "2026-12-29"),
        AcceptedLimitation(LimitedAspect.IMAGE, "the programme list carries no picture per night", verified = "2026-12-29"),
        AcceptedLimitation(LimitedAspect.PRICE, "the programme list prints no price", verified = "2026-12-29"),
        AcceptedLimitation(LimitedAspect.PROMOTERS, "the club presents every night itself", verified = "2026-12-29"),
        AcceptedLimitation(LimitedAspect.SOLD_OUT, "the programme list states no ticket status", verified = "2026-12-29"),
        AcceptedLimitation(LimitedAspect.CANCELLATION, "the programme list has no status, so a cancelled night can only disappear", verified = "2026-12-29")
    )
