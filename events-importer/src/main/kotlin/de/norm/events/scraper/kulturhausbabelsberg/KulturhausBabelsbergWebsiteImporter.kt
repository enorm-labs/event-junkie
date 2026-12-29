package de.norm.events.scraper.kulturhausbabelsberg

import de.norm.events.scraper.AbstractSinglePageWebsiteImporter
import de.norm.events.scraper.AcceptedLimitation
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.LimitedAspect
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.VenueLimitations
import de.norm.events.scraper.blankToNull
import org.jsoup.nodes.Document
import org.springframework.stereotype.Component

/**
 * Website importer for the Kulturhaus Babelsberg, the AWO's house in Potsdam, on Contao. `/de/veranstaltungen/` lists
 * the programme twelve cards a page, about five months ahead, and links the next page (`?page_e206=2`)
 * ([KulturhausBabelsbergListingPageScraper]). Each night's own page adds the text, the shop and the doors
 * ([KulturhausBabelsbergEventPageScraper]). A failed page flags the row, and the upsert keeps what it stored last time.
 *
 * @see <a href="https://kulturhausbabelsberg.de/de/veranstaltungen/">Kulturhaus Babelsberg Veranstaltungen</a>
 */
@Component
class KulturhausBabelsbergWebsiteImporter(
    htmlFetcher: HtmlFetcher
) : AbstractSinglePageWebsiteImporter(htmlFetcher, "Kulturhaus Babelsberg", KulturhausBabelsbergListingPageScraper()::scrape) {
    override val eventSource: EventSource = EventSource.KULTURHAUS_BABELSBERG
    override val listsWholeProgramme: Boolean = true
    override val maxListingPages: Int = MAX_PAGES

    private val eventPageScraper = KulturhausBabelsbergEventPageScraper()

    override val enrichFromEventPage: (ScrapedEvent, Document) -> ScrapedEvent? = eventPageScraper::enrich

    override fun nextListingPage(
        document: Document,
        url: String
    ): String? =
        document
            .selectFirst(NEXT_PAGE)
            ?.absUrl("href")
            ?.blankToNull()

    private companion object {
        const val NEXT_PAGE = ".mod_eventlist .pagination a.next[href]"

        /** A runaway guard; the list ran to two pages. */
        const val MAX_PAGES = 6
    }
}

val KULTURHAUS_BABELSBERG_LIMITATIONS =
    VenueLimitations(
        EventSource.KULTURHAUS_BABELSBERG,
        AcceptedLimitation(LimitedAspect.GENRE, "the site names no genre", verified = "2026-12-16"),
        AcceptedLimitation(LimitedAspect.DOORS_TIME, "only some texts name a doors time", verified = "2026-12-16"),
        AcceptedLimitation(LimitedAspect.PRICE_BOX_OFFICE, "only some texts name a box-office price", verified = "2026-12-16"),
        AcceptedLimitation(LimitedAspect.PROMOTERS, "the AWO runs the house and names no promoter", verified = "2026-12-16"),
        AcceptedLimitation(
            LimitedAspect.TICKET_URL,
            "some nights, the readings and the puppet theatre among them, take reservations by phone or e-mail only, and a talk names no sale",
            verified = "2026-12-29"
        )
    )
