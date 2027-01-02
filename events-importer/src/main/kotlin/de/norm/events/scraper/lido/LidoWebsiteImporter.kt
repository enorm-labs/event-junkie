package de.norm.events.scraper.lido

import de.norm.events.event.EventType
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
 * Website importer for Lido Berlin's Kulturhäuser-platform event listing.
 *
 * Same platform as Astra Kulturhaus, different theme, so it shares the pipeline shape, not
 * the selectors:
 * 1. [HtmlFetcher] fetches the overview (the homepage `/`) conditionally (ETag / Last-Modified).
 * 2. [LidoOverviewPageScraper] parses the articles — date, event type, sold-out flag, status,
 * presenters and artist roster.
 * 3. Each detail page via [LidoDetailPageScraper] — description, prices, ticket URL and image,
 * and the roster of an event the listing shows without its subtitle.
 *
 * @see LidoOverviewPageScraper for overview parsing (date, type, status, artists).
 * @see LidoDetailPageScraper for detail parsing (description, prices, ticket, image).
 * @see <a href="https://www.lido-berlin.de/">Lido Berlin</a>
 */
@Component
class LidoWebsiteImporter(
    htmlFetcher: HtmlFetcher
) : AbstractTwoPageWebsiteImporter(htmlFetcher, LidoOverviewPageScraper()::scrape, LidoDetailPageScraper()::scrape) {
    /** The listing's type is a guess from the title; the event page names the venue's category (#2505). */
    override val detailPageOwns: Set<ScrapedField> = setOf(ScrapedField.IMAGE, ScrapedField.EVENT_TYPE)

    override val eventSource: EventSource = EventSource.LIDO
    override val listsWholeProgramme: Boolean = true

    /**
     * The listing bills its acts under its own guess of the type, and a teaser entry has no type
     * label to guess from. A night the event page types `PARTY` bills nobody, so it keeps no act
     * the listing read from its title (#6018).
     *
     * The acts stay the listing's, except where the listing shows no subtitle and the event page
     * has one. That is the day's own event in the teaser, whose support act only the event page
     * names (#6022).
     */
    override fun fillGapsFromOverview(
        primary: ScrapedEvent,
        fallback: ScrapedEvent
    ): ScrapedEvent {
        val merged = primary.withGapsFrom(fallback)
        val artists =
            when {
                merged.eventType == EventType.PARTY.name -> emptyList()
                fallback.subtitle == null && primary.subtitle != null -> primary.artists
                else -> fallback.artists
            }
        return merged.copy(artists = artists)
    }
}

val LIDO_LIMITATIONS =
    VenueLimitations(
        EventSource.LIDO,
        AcceptedLimitation(
            LimitedAspect.GENRE,
            "the venue labels each event only Concert or Party; style is described only in the prose, and the one known series is set by title",
            verified = "2027-01-02"
        ),
        AcceptedLimitation(LimitedAspect.IMAGE, "some event pages carry no poster and no `og:image`", verified = "2026-12-05")
    )
