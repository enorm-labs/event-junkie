package de.norm.events.scraper.kulturgiesserei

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
 * Website importer for the Kulturgießerei in Schöneiche, a hand-built PHP site. `/veranstaltungen` lists the whole
 * programme, about three months ahead, in one page ([KulturgiessereiListingPageScraper]). Each night's own page adds the
 * doors, the prices, the ticket shop, the text and the acts ([KulturgiessereiEventPageScraper]), so the run costs one GET
 * per night. A failed page flags the row, and the upsert keeps what that page stored last time.
 *
 * @see <a href="https://kulturgiesserei.de/veranstaltungen">Kulturgießerei Veranstaltungen</a>
 */
@Component
class KulturgiessereiWebsiteImporter(
    htmlFetcher: HtmlFetcher
) : AbstractSinglePageWebsiteImporter(htmlFetcher, "Kulturgießerei", KulturgiessereiListingPageScraper()::scrape) {
    override val eventSource: EventSource = EventSource.KULTURGIESSEREI
    override val listsWholeProgramme: Boolean = true

    private val eventPageScraper = KulturgiessereiEventPageScraper()

    override val enrichFromEventPage: (ScrapedEvent, Document) -> ScrapedEvent? = eventPageScraper::enrich
}

val KULTURGIESSEREI_LIMITATIONS =
    VenueLimitations(
        EventSource.KULTURGIESSEREI,
        AcceptedLimitation(LimitedAspect.GENRE, "the site names no genre", verified = "2026-12-16"),
        AcceptedLimitation(LimitedAspect.END_TIME, "the pages print a doors time and a start, never an end", verified = "2026-12-16"),
        AcceptedLimitation(LimitedAspect.PROMOTERS, "the house's association runs the programme and names no promoter", verified = "2026-12-16")
    )
