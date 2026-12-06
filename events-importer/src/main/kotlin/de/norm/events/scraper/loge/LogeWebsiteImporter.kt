package de.norm.events.scraper.loge

import de.norm.events.scraper.AbstractTwoPageWebsiteImporter
import de.norm.events.scraper.AcceptedLimitation
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.LimitedAspect
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.ScrapedField
import de.norm.events.scraper.VenueLimitations
import org.springframework.stereotype.Component

/**
 * Website importer for Loge's Wix Events listing.
 *
 * 1. [HtmlFetcher] fetches `/event-list` conditionally (ETag / Last-Modified).
 * 2. [LogeOverviewPageScraper] discovers events from the embedded `wix-warmup-data` JSON —
 * authoritative for title, date, start time, image and artist roster.
 * 3. Each `/event-details/<slug>` page's schema.org `Event` JSON-LD via [LogeDetailPageScraper]
 * — primary for the ticket price and the confirmed status.
 *
 * @see LogeOverviewPageScraper for overview parsing (discovery, artists, fallback)
 * @see LogeDetailPageScraper for detail parsing (price, status)
 * @see <a href="https://www.loge-berlin.org/event-list">Loge event listing</a>
 */
@Component
class LogeWebsiteImporter(
    htmlFetcher: HtmlFetcher
) : AbstractTwoPageWebsiteImporter(htmlFetcher, LogeOverviewPageScraper()::scrape, LogeDetailPageScraper()::scrape) {
    override val eventSource: EventSource = EventSource.LOGE
    override val detailPageOwns: Set<ScrapedField> = emptySet()

    /**
     * Merges detail-page data ([primary]) with overview data ([fallback]). The detail page
     * (schema.org JSON-LD) is authoritative for price and status. The overview is authoritative for
     * the artist roster (the detail page renders none) and the event type, and supplies the poster
     * (its `mainImage.url` is the canonical original, resized only to bound its bytes, versus the JSON-LD's smaller variant).
     * Either page's date/start time backstops the other.
     */
    override fun fillGapsFromOverview(
        primary: ScrapedEvent,
        fallback: ScrapedEvent
    ): ScrapedEvent =
        primary.withGapsFrom(fallback).copy(
            // The overview's original, bounded by wixFitImage, over the JSON-LD's smaller variant.
            imageUrl = fallback.imageUrl ?: primary.imageUrl,
            // Event type and artists are derived on the overview only.
            eventType = fallback.eventType ?: primary.eventType
        )
}

val LOGE_LIMITATIONS =
    VenueLimitations(
        EventSource.LOGE,
        AcceptedLimitation(
            LimitedAspect.EVENT_TYPE,
            "the venue has no category field; a live-music venue, so an unmarked title defaults to a concert",
            verified = "2026-08-25"
        ),
        AcceptedLimitation(
            LimitedAspect.ARTISTS,
            "a title without a + separator can be a band or an event name, so no act is derived from one",
            verified = "2026-09-30"
        ),
        AcceptedLimitation(LimitedAspect.PROMOTERS, "the venue presents every night itself", verified = "2026-10-13"),
        houseGenre = "Punk"
    )
