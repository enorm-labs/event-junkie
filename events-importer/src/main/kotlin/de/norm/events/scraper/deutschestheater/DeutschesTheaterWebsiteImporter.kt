package de.norm.events.scraper.deutschestheater

import de.norm.events.scraper.AbstractSinglePageWebsiteImporter
import de.norm.events.scraper.AcceptedLimitation
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.LimitedAspect
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.SharedPages
import de.norm.events.scraper.VenueLimitations
import org.springframework.stereotype.Component

/**
 * Website importer for the Deutsches Theater, a server-rendered TYPO3 site. The Spielplan
 * (`/programm/spielplan`) is one page with every announced performance: the next two months in
 * full, then the premieres and the early sales up to four months ahead.
 *
 * All performances of a production link one page, so it is read once for the text and the image. The
 * English version is not read: every page links one, but about a third of the links answer 404.
 * The site has no `robots.txt`.
 *
 * @see DeutschesTheaterSpielplanScraper for the listing.
 * @see DeutschesTheaterProductionPageScraper for the production page.
 * @see <a href="https://www.deutschestheater.de/programm/spielplan">Deutsches Theater Spielplan</a>
 */
@Component
class DeutschesTheaterWebsiteImporter(
    htmlFetcher: HtmlFetcher
) : AbstractSinglePageWebsiteImporter(htmlFetcher, "Deutsches Theater", DeutschesTheaterSpielplanScraper()::scrape) {
    override val eventSource: EventSource = EventSource.DEUTSCHES_THEATER

    override val listsWholeProgramme: Boolean = true

    override val sharedPages: SharedPages<DeutschesTheaterProduction> =
        SharedPages(DeutschesTheaterProductionPageScraper()::scrape, ::withProduction)

    private fun withProduction(
        production: DeutschesTheaterProduction,
        event: ScrapedEvent
    ): ScrapedEvent = event.copy(description = production.description, imageUrl = production.imageUrl)
}

val DEUTSCHES_THEATER_LIMITATIONS =
    VenueLimitations(
        EventSource.DEUTSCHES_THEATER,
        AcceptedLimitation(LimitedAspect.DOORS_TIME, "the site states one start time per performance", verified = "2026-12-21"),
        AcceptedLimitation(LimitedAspect.START_TIME, "a premiere months ahead is announced with its date only", verified = "2026-12-21"),
        AcceptedLimitation(LimitedAspect.END_TIME, "the site gives no end for talks, concerts and new productions", verified = "2026-12-21"),
        AcceptedLimitation(
            LimitedAspect.PRICE,
            "neither the programme nor the production page prints a price, only a general table by price class",
            verified = "2026-12-21"
        ),
        AcceptedLimitation(LimitedAspect.TICKET_URL, "a sold-out, free or not yet released performance links no shop", verified = "2026-12-21"),
        AcceptedLimitation(LimitedAspect.IMAGE, "the pages of most talks and public rehearsals, and of a few plays, show no picture", verified = "2026-12-21"),
        AcceptedLimitation(
            LimitedAspect.ARTISTS,
            "a play credits its author and director, and the ensemble's cast is on the production page only",
            verified = "2026-12-21"
        ),
        AcceptedLimitation(LimitedAspect.GENRE, "the site tags a format or a theme, never a genre", verified = "2026-12-21"),
        AcceptedLimitation(LimitedAspect.PROMOTERS, "the house produces its own programme and names a partner only in the text", verified = "2026-12-21")
    )
