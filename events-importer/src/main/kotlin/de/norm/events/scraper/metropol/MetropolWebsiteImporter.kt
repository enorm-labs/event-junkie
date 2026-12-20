package de.norm.events.scraper.metropol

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
 * Website importer for Metropol Berlin's Events-Manager programme.
 *
 * 1. [HtmlFetcher] fetches the unpaginated `/events/` listing conditionally (ETag / Last-Modified).
 * 2. [MetropolOverviewPageScraper] discovers every `li.ev` row — the only source for the category,
 * and the source of the support acts.
 * 3. Each `/event/<iso-date-slug>/` page via [MetropolDetailPageScraper] — promoter, subtitle,
 * poster, description, ticket link, presale price, the doors time, and the notice that explains a status badge.
 *
 * @see MetropolOverviewPageScraper for listing parsing (discovery, support acts, fallback).
 * @see MetropolDetailPageScraper for detail parsing (promoter, image, ticket, description).
 * @see <a href="https://metropol-berlin.de/events">Metropol event listing</a>
 */
@Component
class MetropolWebsiteImporter(
    htmlFetcher: HtmlFetcher
) : AbstractTwoPageWebsiteImporter(htmlFetcher, MetropolOverviewPageScraper()::scrape, MetropolDetailPageScraper()::scrape) {
    /** The listing's subtitle is the support line; a good run stores the event page's tour name (#2505). */
    override val detailPageOwns: Set<ScrapedField> = setOf(ScrapedField.IMAGE, ScrapedField.SUBTITLE, ScrapedField.PRICES)

    override val eventSource: EventSource = EventSource.METROPOL
    override val listsWholeProgramme: Boolean = true

    /**
     * Merges detail-page data ([primary]) with listing data ([fallback]). The detail page wins on
     * everything it carries — notably the times, where only it has the doors. The listing fills the
     * type, which the detail page sets only for a party its text names. The roster is rebuilt:
     * headliner from the detail title, support acts from the listing's support line. A party's DJs
     * come from the detail text only.
     */
    override fun fillGapsFromOverview(
        primary: ScrapedEvent,
        fallback: ScrapedEvent
    ): ScrapedEvent =
        primary.withGapsFrom(fallback).copy(
            // Rebuild from the detail headliner plus the listing's support acts.
            artists = buildMetropolArtists(primary.title, fallback.subtitle, primary.eventType ?: fallback.eventType) + primary.artists
        )
}

val METROPOL_LIMITATIONS =
    VenueLimitations(
        EventSource.METROPOL,
        AcceptedLimitation(
            LimitedAspect.PRICE,
            "most nights print no figure and link a ticket shop; a Vorverkauf amount in the fact block is read",
            verified = "2026-12-20"
        ),
        AcceptedLimitation(
            LimitedAspect.GENRE,
            "the pages carry no style; the listing's one category names the event type (Konzert, Party), not a genre",
            verified = "2026-11-30"
        )
    )
