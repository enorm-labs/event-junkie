package de.norm.events.scraper.backsteinboot

import de.norm.events.scraper.AbstractSinglePageWebsiteImporter
import de.norm.events.scraper.AcceptedLimitation
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.LimitedAspect
import de.norm.events.scraper.VenueLimitations
import org.springframework.stereotype.Component

/**
 * Website importer for Backsteinboot, a Cargo site with no API. The programme page lists every coming night in
 * server-rendered HTML, with no page per event ([BacksteinbootProgrammePageScraper]). Past nights move to the year
 * archives (`/2026`), which the importer does not read.
 *
 * @see <a href="https://backsteinboot.org/program-(landing-page)-1">Backsteinboot programme</a>
 */
@Component
class BacksteinbootWebsiteImporter(
    htmlFetcher: HtmlFetcher
) : AbstractSinglePageWebsiteImporter(htmlFetcher, "Backsteinboot", BacksteinbootProgrammePageScraper()::scrape) {
    override val eventSource: EventSource = EventSource.BACKSTEINBOOT
    override val listsWholeProgramme: Boolean = true
}

val BACKSTEINBOOT_LIMITATIONS =
    VenueLimitations(
        EventSource.BACKSTEINBOOT,
        AcceptedLimitation(LimitedAspect.PER_EVENT_PAGE, "the programme page is the only page an event has", verified = "2026-12-17"),
        AcceptedLimitation(
            LimitedAspect.DESCRIPTION,
            "a card names its format, collaborators, artists and entry, and carries no text",
            verified = "2026-12-17"
        ),
        AcceptedLimitation(LimitedAspect.IMAGE, "the site loads each card's pictures by script from a Cargo hash", verified = "2026-12-17"),
        AcceptedLimitation(LimitedAspect.GENRE, "the site names no style per night", verified = "2026-12-17"),
        AcceptedLimitation(
            LimitedAspect.PRICE,
            "a club night links its ticket page and prints no price, and other nights take a donation",
            verified = "2026-12-17"
        ),
        AcceptedLimitation(LimitedAspect.DOORS_TIME, "a card states a start and an end, no doors time", verified = "2026-12-17"),
        AcceptedLimitation(LimitedAspect.SOLD_OUT, "the site has no ticket status; a club night links its Resident Advisor page", verified = "2026-12-17"),
        AcceptedLimitation(LimitedAspect.CANCELLATION, "the site has no status field, so a cancelled event can only disappear", verified = "2026-12-17"),
        AcceptedLimitation(LimitedAspect.EVENT_DATE, "a weekly card prints a weekday and no date, and is skipped", verified = "2026-12-17")
    )
