package de.norm.events.scraper.gedaechtniskirche

import de.norm.events.scraper.AbstractSinglePageWebsiteImporter
import de.norm.events.scraper.AcceptedLimitation
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.LimitedAspect
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.VenueLimitations
import org.jsoup.nodes.Document
import org.springframework.stereotype.Component

/**
 * Website importer for the Kaiser-Wilhelm-Gedächtnis-Kirche on Breitscheidplatz. The site is TYPO3, and its
 * online calendar (`/programm/veranstaltungsueberblick/online-kalender`) renders the parish's ChurchDesk
 * calendar server-side, about three months on one page. ChurchDesk's API needs a partner token, and the site
 * embeds no public widget, so the HTML is the source.
 *
 * Each kept event's own page is read for the prose, the doors, the length, the price, the ticket link and the
 * image. A failed page flags its event, so the upsert keeps what it stored last time.
 *
 * @see GedaechtniskircheCalendarScraper for the listing and the scope filter.
 * @see GedaechtniskircheEventPageScraper for the event page.
 * @see <a href="https://www.gedaechtniskirche-berlin.de/programm/veranstaltungsueberblick/online-kalender">Online-Kalender</a>
 */
@Component
class GedaechtniskircheWebsiteImporter(
    htmlFetcher: HtmlFetcher
) : AbstractSinglePageWebsiteImporter(htmlFetcher, "the Gedächtniskirche calendar", GedaechtniskircheCalendarScraper()::scrape) {
    override val eventSource: EventSource = EventSource.GEDAECHTNISKIRCHE
    override val enrichFromEventPage: (ScrapedEvent, Document) -> ScrapedEvent? = GedaechtniskircheEventPageScraper()::scrape
}

val GEDAECHTNISKIRCHE_LIMITATIONS =
    VenueLimitations(
        EventSource.GEDAECHTNISKIRCHE,
        AcceptedLimitation(LimitedAspect.SOLD_OUT, "the site states no ticket status", verified = "2026-12-17"),
        AcceptedLimitation(
            LimitedAspect.PRICE,
            "a guest concert sold through an outside shop prints no price, and a BlueChurch service names none",
            verified = "2026-12-18"
        ),
        AcceptedLimitation(
            LimitedAspect.PRICE_BOX_OFFICE,
            "an event page prints one price line, the regular price before the concession",
            verified = "2026-12-17"
        ),
        AcceptedLimitation(
            LimitedAspect.GENRE,
            "the calendar has no category per event, so only the series or a title word names a style",
            verified = "2026-12-17"
        ),
        AcceptedLimitation(
            LimitedAspect.ARTISTS,
            "a title that is only a programme name, such as an InSpirit night's song title, names no act",
            verified = "2026-12-17"
        ),
        AcceptedLimitation(
            LimitedAspect.PROMOTERS,
            "the church presents its own concerts and names an outside presenter only in the title",
            verified = "2026-12-18"
        )
    )
