package de.norm.events.scraper.bricks

import de.norm.events.common.BERLIN
import de.norm.events.scraper.AbstractSinglePageWebsiteImporter
import de.norm.events.scraper.AcceptedLimitation
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.LimitedAspect
import de.norm.events.scraper.VenueLimitations
import org.springframework.stereotype.Component
import java.time.Clock

/**
 * Bricks' `/events-guestlist` page, a Squarespace page that holds the whole programme, about three weeks ahead.
 * The nights are text blocks on a plain page, not a Squarespace events collection, and robots.txt disallows `?format=json`.
 * A night's `Gästeliste` button leads to a sign-up form, not a page about the night, so the listing is every row's URL.
 */
@Component
class BricksWebsiteImporter(
    htmlFetcher: HtmlFetcher,
    clock: Clock = Clock.system(BERLIN)
) : AbstractSinglePageWebsiteImporter(htmlFetcher, "Bricks", BricksOverviewPageScraper(clock)::scrape) {
    override val eventSource: EventSource = EventSource.BRICKS
    override val listsWholeProgramme: Boolean = true
}

val BRICKS_LIMITATIONS =
    VenueLimitations(
        EventSource.BRICKS,
        AcceptedLimitation(LimitedAspect.ARTISTS, "most nights name no DJ; the ones the running text names are read", verified = "2026-12-31"),
        AcceptedLimitation(LimitedAspect.PRICE, "the programme page carries no price", verified = "2026-12-30"),
        AcceptedLimitation(LimitedAspect.DOORS_TIME, "the site publishes one time per night, the opening", verified = "2026-12-30"),
        AcceptedLimitation(LimitedAspect.END_TIME, "the programme page states no closing time", verified = "2026-12-30"),
        AcceptedLimitation(LimitedAspect.PER_EVENT_PAGE, "the venue's whole programme is one page", verified = "2026-12-30"),
        AcceptedLimitation(LimitedAspect.EVENT_TYPE, "the venue publishes no categories; every night is a DJ party", verified = "2026-12-30"),
        AcceptedLimitation(
            LimitedAspect.PROMOTERS,
            "the programme page names a crew only in a title, and the venue's own series name none",
            verified = "2026-12-31"
        ),
        houseGenre = "Hip Hop, R&B"
    )
