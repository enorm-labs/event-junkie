package de.norm.events.scraper.flughafentempelhof

import de.norm.events.scraper.AbstractTwoPageWebsiteImporter
import de.norm.events.scraper.AcceptedLimitation
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.LimitedAspect
import de.norm.events.scraper.ScrapedField
import de.norm.events.scraper.VenueLimitations
import org.springframework.stereotype.Component

/**
 * Flughafen Tempelhof's TYPO3 programme: the `sf_event_mgt` listing, then each kept event's own page.
 *
 * The listing is the whole programme, grouped in theme sliders. Its search form posts a signed request, so it is not
 * used. The event page adds the year, the organiser, the doors, the price and the ticket link, and its prose replaces
 * the card's one-line teaser.
 */
@Component
class FlughafenTempelhofWebsiteImporter(
    htmlFetcher: HtmlFetcher
) : AbstractTwoPageWebsiteImporter(
        htmlFetcher,
        FlughafenTempelhofOverviewPageScraper()::scrape,
        FlughafenTempelhofDetailPageScraper()::scrape
    ) {
    override val eventSource: EventSource = EventSource.FLUGHAFEN_TEMPELHOF
    override val listsWholeProgramme: Boolean = true
    override val detailPageOwns: Set<ScrapedField> = setOf(ScrapedField.IMAGE, ScrapedField.DESCRIPTION)
}

val FLUGHAFEN_TEMPELHOF_LIMITATIONS =
    VenueLimitations(
        EventSource.FLUGHAFEN_TEMPELHOF,
        AcceptedLimitation(LimitedAspect.GENRE, "the site files an event under a theme and a format, never a genre", verified = "2026-12-15"),
        AcceptedLimitation(
            LimitedAspect.PRICE,
            "a concert page prints only `Ticket erforderlich!` and links the promoter's shop for the prices",
            verified = "2026-12-15"
        ),
        AcceptedLimitation(LimitedAspect.DOORS_TIME, "a concert page prints only the start time", verified = "2026-12-15")
    )
