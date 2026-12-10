package de.norm.events.scraper.nachtklub808

import de.norm.events.scraper.AbstractSinglePageWebsiteImporter
import de.norm.events.scraper.AcceptedLimitation
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.LimitedAspect
import de.norm.events.scraper.VenueLimitations
import org.springframework.stereotype.Component

/**
 * Website importer for 808 Nachtklub Berlin: the one-pager alone, whose `EventList` island holds every night.
 *
 * @see Nachtklub808OverviewPageScraper for the island props and the opening hours.
 */
@Component
class Nachtklub808WebsiteImporter(
    htmlFetcher: HtmlFetcher
) : AbstractSinglePageWebsiteImporter(htmlFetcher, "808 Nachtklub", Nachtklub808OverviewPageScraper()::scrape) {
    override val eventSource: EventSource = EventSource.NACHTKLUB_808
    override val listsWholeProgramme: Boolean = true
}

val NACHTKLUB_808_LIMITATIONS =
    VenueLimitations(
        EventSource.NACHTKLUB_808,
        AcceptedLimitation(LimitedAspect.DOORS_TIME, "the club names one opening hour per weekday, which is read as the start", verified = "2026-10-08"),
        AcceptedLimitation(LimitedAspect.PRICE, "the page names no entry price per night", verified = "2026-10-08"),
        AcceptedLimitation(LimitedAspect.IMAGE, "the programme is a text list with no posters", verified = "2026-10-08"),
        AcceptedLimitation(LimitedAspect.DESCRIPTION, "each night is a name and a DJ list, with no text", verified = "2026-10-08"),
        AcceptedLimitation(LimitedAspect.GENRE, "no night names a style", verified = "2026-10-08"),
        AcceptedLimitation(LimitedAspect.PER_EVENT_PAGE, "a night has no page of its own", verified = "2026-10-13"),
        AcceptedLimitation(
            LimitedAspect.PROMOTERS,
            "a collective is named only in the title, and read only where the title marks its host: hosted by, presents, invites, meets",
            verified = "2026-11-15",
            issue = 5080
        ),
        AcceptedLimitation(
            LimitedAspect.TICKET_URL,
            "the club sells no tickets online: entry is at the door, through a table reservation or the guest list",
            verified = "2026-12-10"
        )
    )
