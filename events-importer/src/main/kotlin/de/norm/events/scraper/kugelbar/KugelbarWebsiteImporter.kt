package de.norm.events.scraper.kugelbar

import de.norm.events.scraper.AbstractSinglePageWebsiteImporter
import de.norm.events.scraper.AcceptedLimitation
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.LimitedAspect
import de.norm.events.scraper.VenueLimitations
import org.springframework.stereotype.Component

/**
 * Website importer for the Kugelbar, a WordPress site whose `/neues/` page lists every event in one hidden list.
 *
 * The REST type `event` has the titles but no times, so the page is read instead. An event page adds only a blurb that
 * points to Instagram, so it is not fetched. One request per import.
 */
@Component
class KugelbarWebsiteImporter(
    htmlFetcher: HtmlFetcher
) : AbstractSinglePageWebsiteImporter(htmlFetcher, "Kugelbar", KugelbarOverviewPageScraper()::scrape) {
    override val eventSource: EventSource = EventSource.KUGELBAR
    override val listsWholeProgramme: Boolean = true
}

val KUGELBAR_LIMITATIONS =
    VenueLimitations(
        EventSource.KUGELBAR,
        AcceptedLimitation(LimitedAspect.DESCRIPTION, "an event page carries one line and sends the reader to instagram", verified = "2026-12-22"),
        AcceptedLimitation(LimitedAspect.IMAGE, "every poster is a drawn svg of the title, not a picture of the night", verified = "2026-12-22"),
        AcceptedLimitation(LimitedAspect.PRICE, "the site prints no price", verified = "2026-12-22"),
        AcceptedLimitation(LimitedAspect.TICKET_URL, "the site sells no tickets", verified = "2026-12-22"),
        AcceptedLimitation(LimitedAspect.ARTISTS, "a night names its host or none, and the slow decks djs apply for slots", verified = "2026-12-22")
    )
