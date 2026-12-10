package de.norm.events.scraper.kuehlspot

import de.norm.events.scraper.AbstractSinglePageWebsiteImporter
import de.norm.events.scraper.AcceptedLimitation
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.LimitedAspect
import de.norm.events.scraper.VenueLimitations
import org.springframework.stereotype.Component

/**
 * Website importer for the Kühlspot Social Club, a hand-edited WordPress and Elementor one-pager. The home
 * page's events section is the whole programme, about a month ahead, parsed by [KuehlspotOverviewPageScraper].
 * There is no event post type and no page per night, so the WordPress REST API has nothing to add.
 *
 * A date can carry a matinée and an evening show, so a night's identity is its date and title.
 *
 * @see <a href="https://kuehlspot.com/#events">Kühlspot events</a>
 */
@Component
class KuehlspotWebsiteImporter(
    htmlFetcher: HtmlFetcher
) : AbstractSinglePageWebsiteImporter(htmlFetcher, "Kühlspot Social Club", KuehlspotOverviewPageScraper()::scrape) {
    override val eventSource: EventSource = EventSource.KUEHLSPOT
    override val listsWholeProgramme: Boolean = true
}

val KUEHLSPOT_LIMITATIONS =
    VenueLimitations(
        EventSource.KUEHLSPOT,
        AcceptedLimitation(
            LimitedAspect.DESCRIPTION,
            "a night's text block often lists only the musicians and their instruments, which become the line-up",
            verified = "2026-11-15"
        ),
        AcceptedLimitation(LimitedAspect.SUBTITLE, "each night has a date line, a title and a line-up, no second title line", verified = "2026-10-16"),
        AcceptedLimitation(LimitedAspect.END_TIME, "the site states a curfew for musicians, not an end per night", verified = "2026-10-16"),
        AcceptedLimitation(LimitedAspect.IMAGE, "the events section carries no pictures", verified = "2026-10-16"),
        AcceptedLimitation(LimitedAspect.TICKET_URL, "admission is a donation at the door and nothing is sold online", verified = "2026-10-16"),
        AcceptedLimitation(LimitedAspect.GENRE, "the site names no style per night", verified = "2026-10-16"),
        AcceptedLimitation(LimitedAspect.PRICE, "entry is a donation range with no single figure, so the wording is kept as the note", verified = "2026-10-23"),
        AcceptedLimitation(LimitedAspect.PRICE_PRESALE, "admission is a donation at the door and nothing is sold in advance", verified = "2026-10-16"),
        AcceptedLimitation(LimitedAspect.PRICE_BOX_OFFICE, "admission is a sliding-scale donation, kept as a price note", verified = "2026-10-16"),
        AcceptedLimitation(LimitedAspect.PROMOTERS, "a night names its host only when a guest association runs it", verified = "2026-10-19"),
        AcceptedLimitation(LimitedAspect.SOLD_OUT, "the site states no ticket status", verified = "2026-10-16"),
        AcceptedLimitation(
            LimitedAspect.CANCELLATION,
            "the site has no status field; a postponed or cancelled night is marked only by a word in its date heading, which is read",
            verified = "2026-12-10"
        ),
        AcceptedLimitation(
            LimitedAspect.PER_EVENT_PAGE,
            "the site publishes no page per night, so every night points at the home page",
            verified = "2026-10-16"
        ),
        AcceptedLimitation(LimitedAspect.EVENT_TYPE, "the site files no kind per night, so every night is typed as a concert", verified = "2026-12-10")
    )
