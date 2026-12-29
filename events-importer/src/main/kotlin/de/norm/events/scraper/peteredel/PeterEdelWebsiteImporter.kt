package de.norm.events.scraper.peteredel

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
 * Website importer for Kulturhaus Peter Edel's static programme site.
 *
 * The whole programme is one page of cards, 26 events from this month to June 2027 at capture
 * ([PeterEdelOverviewPageScraper]). Each card links its own event page, which adds doors, the ticket shop and the
 * description ([PeterEdelDetailPageScraper]): one request per event on top of the listing.
 *
 * @see <a href="https://www.peteredel.de/events/">Kulturhaus Peter Edel</a>
 */
@Component
class PeterEdelWebsiteImporter(
    htmlFetcher: HtmlFetcher
) : AbstractTwoPageWebsiteImporter(htmlFetcher, PeterEdelOverviewPageScraper()::scrape, PeterEdelDetailPageScraper()::scrape) {
    override val eventSource: EventSource = EventSource.PETER_EDEL
    override val listsWholeProgramme: Boolean = true

    /** The card holds a blurb for three events in 26; a failed event page keeps the stored description. */
    override val detailPageOwns: Set<ScrapedField> = setOf(ScrapedField.DESCRIPTION)

    /** The event page adds doors, ticket shop and description; the card's title and status stand. */
    override fun fillGapsFromOverview(
        primary: ScrapedEvent,
        fallback: ScrapedEvent
    ): ScrapedEvent = primary.withGapsFrom(fallback).copy(title = fallback.title)
}

val PETER_EDEL_LIMITATIONS =
    VenueLimitations(
        EventSource.PETER_EDEL,
        AcceptedLimitation(
            LimitedAspect.ARTISTS,
            "the venue names no performer apart from the title, so an act needs a support billing " +
                "or a quoted show, and for a concert also a tour, a quoted work in the subtitle or a `- mit <name>` tail",
            verified = "2026-12-29"
        ),
        AcceptedLimitation(
            LimitedAspect.GENRE,
            "the venue names styles only for its dance café (`Indie & Wave Tanzcafé`); every other event has no genre",
            verified = "2026-12-29"
        ),
        AcceptedLimitation(
            LimitedAspect.PROMOTERS,
            "the house is the `Veranstalter` of most nights; a guest collective is named only in the title (`Sip&Smash X Deck 2 Deck Kollektiv`)",
            verified = "2026-12-29"
        )
    )
