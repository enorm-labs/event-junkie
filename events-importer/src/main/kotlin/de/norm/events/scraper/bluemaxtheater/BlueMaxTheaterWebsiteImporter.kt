package de.norm.events.scraper.bluemaxtheater

import de.norm.events.scraper.AbstractSinglePageWebsiteImporter
import de.norm.events.scraper.AcceptedLimitation
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.LimitedAspect
import de.norm.events.scraper.VenueLimitations
import org.springframework.stereotype.Component

/**
 * Website importer for the BlueMax Theater at Potsdamer Platz. `bluemax.theater` redirects to the house's page on
 * showslot.com, whose server-rendered cards are the whole programme, about two years ahead. Each card is a run of several
 * weeks, stored as one event with an end date (EVENT_SCOPE.md).
 *
 * The calendar on potsdamerplatz.de lists the same shows and can differ by a day. The theatre's own page wins.
 */
@Component
class BlueMaxTheaterWebsiteImporter(
    htmlFetcher: HtmlFetcher
) : AbstractSinglePageWebsiteImporter(htmlFetcher, "BlueMax Theater", BlueMaxTheaterOverviewPageScraper()::scrape) {
    override val eventSource: EventSource = EventSource.BLUEMAX_THEATER

    override val listsWholeProgramme: Boolean = true
}

val BLUEMAX_THEATER_LIMITATIONS =
    VenueLimitations(
        EventSource.BLUEMAX_THEATER,
        AcceptedLimitation(LimitedAspect.START_TIME, "the page names the run's days and never a curtain time", verified = "2026-12-21"),
        AcceptedLimitation(LimitedAspect.DOORS_TIME, "the page names no door time", verified = "2026-12-21"),
        AcceptedLimitation(LimitedAspect.PRICE, "prices are only in the ticket shop", verified = "2026-12-21"),
        AcceptedLimitation(LimitedAspect.TICKET_URL, "a card links the show's page, and the shop link is behind it", verified = "2026-12-21"),
        AcceptedLimitation(LimitedAspect.ARTISTS, "a card names the show, never its cast", verified = "2026-12-21"),
        AcceptedLimitation(LimitedAspect.GENRE, "a card names no musical style", verified = "2026-12-21"),
        AcceptedLimitation(LimitedAspect.PROMOTERS, "the producer runs the house and presents its own shows there", verified = "2026-12-21")
    )
