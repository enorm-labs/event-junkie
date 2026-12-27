package de.norm.events.scraper.apostelpaulus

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
 * Website importer for the Apostel-Paulus-Kirche in Schöneberg. The parish site `ev-apg.de` embeds its
 * concert calendar as a ChurchDesk widget, so the source URL is the widget's own page
 * (`widget.churchdesk.com/de/w/2659/event/465RgMSbRi5g/1/-`), which renders 20 events per page with the data
 * as JSON. The walk follows the page count the data states.
 *
 * The widget truncates the text, so each event's page on the parish site is read for the whole text, the
 * promoter and the ticket link. A failed page flags its event, so the upsert keeps the text stored last time.
 *
 * @see ApostelPaulusKircheWidgetScraper for the widget page.
 * @see ApostelPaulusKircheEventPageScraper for the event page.
 * @see <a href="https://www.ev-apg.de/termine/konzerte-kultur">Apostel-Paulus-Kirche Konzerte & Kultur</a>
 */
@Component
class ApostelPaulusKircheWebsiteImporter(
    htmlFetcher: HtmlFetcher
) : AbstractSinglePageWebsiteImporter(htmlFetcher, "the Apostel-Paulus-Kirche widget", WIDGET::scrape) {
    override val eventSource: EventSource = EventSource.APOSTEL_PAULUS_KIRCHE
    override val maxListingPages: Int = MAX_PAGES
    override val enrichFromEventPage: (ScrapedEvent, Document) -> ScrapedEvent? = ApostelPaulusKircheEventPageScraper()::scrape

    override fun nextListingPage(
        document: Document,
        url: String
    ): String? = WIDGET.nextPage(document, url)

    private companion object {
        val WIDGET = ApostelPaulusKircheWidgetScraper()

        /** A runaway guard on the page walk; the widget holds about four pages of 20. */
        const val MAX_PAGES = 10
    }
}

val APOSTEL_PAULUS_KIRCHE_LIMITATIONS =
    VenueLimitations(
        EventSource.APOSTEL_PAULUS_KIRCHE,
        AcceptedLimitation(
            LimitedAspect.DOORS_TIME,
            "the site states one start time per event, and doors only as `Ab 1/2 Stunde vor Beginn`",
            verified = "2026-12-14"
        ),
        AcceptedLimitation(LimitedAspect.PRICE_BOX_OFFICE, "the site prints one price, usually the lowest presale tier", verified = "2026-12-14"),
        AcceptedLimitation(LimitedAspect.SOLD_OUT, "the site states no ticket status", verified = "2026-12-14"),
        AcceptedLimitation(LimitedAspect.ARTISTS, "a Candlelight programme names no ensemble", verified = "2026-12-14"),
        AcceptedLimitation(LimitedAspect.GENRE, "the categories are the church's channels, so only a title word names a style", verified = "2026-12-14"),
        AcceptedLimitation(
            LimitedAspect.PROMOTERS,
            "a page credits a promoter only on a Veranstalter line, which most lack",
            verified = "2026-12-15"
        ),
        AcceptedLimitation(
            LimitedAspect.TICKET_URL,
            "a guest concert may sell only by phone, at presale offices or at the door, and link no shop",
            verified = "2026-12-27"
        )
    )
