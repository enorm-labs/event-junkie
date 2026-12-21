package de.norm.events.scraper.gorki

import de.norm.events.scraper.AbstractSinglePageWebsiteImporter
import de.norm.events.scraper.AcceptedLimitation
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.LimitedAspect
import de.norm.events.scraper.ScrapedField
import de.norm.events.scraper.SecondLanguagePage
import de.norm.events.scraper.SharedPages
import de.norm.events.scraper.VenueLimitations
import org.springframework.stereotype.Component

/**
 * Website importer for the Maxim Gorki Theater, a server-rendered Next.js site. The Spielplan
 * (`/de/spielplan`) is one page with every date of the next two months.
 *
 * All dates of a production link one page, so it is read once for the text and the image. That page
 * links its English version, which translates the text. `robots.txt` disallows `/api/` but allows
 * `/api/media/file/`, where the images are.
 *
 * @see GorkiSpielplanScraper for the listing.
 * @see GorkiProductionPageScraper for the production page.
 * @see <a href="https://www.gorki.de/de/spielplan">Maxim Gorki Theater Spielplan</a>
 */
@Component
class GorkiWebsiteImporter(
    htmlFetcher: HtmlFetcher
) : AbstractSinglePageWebsiteImporter(htmlFetcher, "Maxim Gorki Theater", GorkiSpielplanScraper()::scrape) {
    override val eventSource: EventSource = EventSource.MAXIM_GORKI_THEATER

    override val listsWholeProgramme: Boolean = true

    private val productionPageScraper = GorkiProductionPageScraper()

    override val sharedPages: SharedPages<GorkiProduction> =
        SharedPages(
            productionPageScraper::scrape,
            GorkiProduction::applyTo,
            pageOwns = setOf(ScrapedField.IMAGE, ScrapedField.DESCRIPTION),
            secondLanguage = SecondLanguagePage("en", productionPageScraper::description)
        )
}

val MAXIM_GORKI_THEATER_LIMITATIONS =
    VenueLimitations(
        EventSource.MAXIM_GORKI_THEATER,
        AcceptedLimitation(LimitedAspect.DOORS_TIME, "the site states one start time per date", verified = "2026-12-21"),
        AcceptedLimitation(LimitedAspect.PRICE, "neither the programme nor the production page prints a price", verified = "2026-12-21"),
        AcceptedLimitation(LimitedAspect.TICKET_URL, "a free date links no shop", verified = "2026-12-21"),
        AcceptedLimitation(
            LimitedAspect.ARTISTS,
            "a date names the director or the artist, and the cast is on the production page only",
            verified = "2026-12-21"
        ),
        AcceptedLimitation(LimitedAspect.GENRE, "the site names no format or genre", verified = "2026-12-21"),
        AcceptedLimitation(LimitedAspect.PROMOTERS, "the house produces its own programme", verified = "2026-12-21")
    )
