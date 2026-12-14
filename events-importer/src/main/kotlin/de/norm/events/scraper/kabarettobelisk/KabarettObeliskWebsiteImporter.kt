package de.norm.events.scraper.kabarettobelisk

import de.norm.events.scraper.AbstractTwoPageWebsiteImporter
import de.norm.events.scraper.AcceptedLimitation
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.LimitedAspect
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.VenueLimitations
import de.norm.events.scraper.nextReservixVenuePage
import org.jsoup.nodes.Document
import org.springframework.stereotype.Component

/**
 * The Obelisk's own Wix site names its shows but no dates, and sells through a Reservix white-label
 * shop whose `robots.txt` disallows `/events`. The source is the venue's page on `www.reservix.de`,
 * as for ART Stalker, 8 events to a page; each card is followed to its event page for the blurb and
 * the price. Club Charlotte upstairs is its own venue (#6491): Reservix lists none of its nights.
 *
 * The listing owns the billing: an event page's `h1` lacks the card's subtitle, where a long show
 * title names its performers. A card that bills nobody takes the cast the event page's blurb names.
 */
@Component
class KabarettObeliskWebsiteImporter(
    htmlFetcher: HtmlFetcher
) : AbstractTwoPageWebsiteImporter(
        htmlFetcher,
        { document, _ -> OVERVIEW_SCRAPER.scrape(document) },
        KabarettObeliskDetailPageScraper()::scrape
    ) {
    override val eventSource: EventSource = EventSource.KABARETT_OBELISK

    override fun nextOverviewPage(
        document: Document,
        url: String
    ): String? = document.nextReservixVenuePage(url)

    override fun fillGapsFromOverview(
        primary: ScrapedEvent,
        fallback: ScrapedEvent
    ): ScrapedEvent =
        primary.withGapsFrom(fallback).copy(
            title = fallback.title,
            subtitle = fallback.subtitle,
            eventType = fallback.eventType,
            artists = fallback.artists.ifEmpty { primary.artists }
        )
}

val KABARETT_OBELISK_LIMITATIONS =
    VenueLimitations(
        EventSource.KABARETT_OBELISK,
        AcceptedLimitation(LimitedAspect.DOORS_TIME, "the shop publishes only the start", verified = "2026-12-13"),
        AcceptedLimitation(LimitedAspect.PRICE_BOX_OFFICE, "the shop publishes only its cheapest online ticket", verified = "2026-12-13"),
        AcceptedLimitation(LimitedAspect.GENRE, "every show is cabaret or comedy, which the event type already says", verified = "2026-12-13"),
        AcceptedLimitation(LimitedAspect.PROMOTERS, "the house presents every show itself", verified = "2026-12-13"),
        AcceptedLimitation(LimitedAspect.ARTISTS, "the monthly comedy night keeps its guests secret", verified = "2026-12-14")
    )

private val OVERVIEW_SCRAPER = KabarettObeliskOverviewPageScraper()
