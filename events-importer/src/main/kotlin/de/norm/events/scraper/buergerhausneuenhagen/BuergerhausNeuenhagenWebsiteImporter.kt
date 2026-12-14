package de.norm.events.scraper.buergerhausneuenhagen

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
 * Website importer for the Bürgerhaus Neuenhagen, the municipality's house on Verwaltungsportal, a CMS that Brandenburg
 * towns share. The Kulturhaus J. R. Becher in Falkensee runs the same one.
 *
 * `/veranstaltungen/index.php` lists the whole programme, about a year ahead, in one page
 * ([BuergerhausNeuenhagenListingPageScraper]). Each night's own page adds the text, the promoter and the ticket shop
 * ([BuergerhausNeuenhagenEventPageScraper]), so the run costs one GET per night. A failed page flags the row, and the
 * upsert keeps what that page stored last time.
 *
 * @see <a href="https://www.buergerhaus-neuenhagen.de/veranstaltungen/index.php">Bürgerhaus Neuenhagen Veranstaltungen</a>
 */
@Component
class BuergerhausNeuenhagenWebsiteImporter(
    htmlFetcher: HtmlFetcher
) : AbstractSinglePageWebsiteImporter(htmlFetcher, "Bürgerhaus Neuenhagen", BuergerhausNeuenhagenListingPageScraper()::scrape) {
    override val eventSource: EventSource = EventSource.BUERGERHAUS_NEUENHAGEN
    override val listsWholeProgramme: Boolean = true

    private val eventPageScraper = BuergerhausNeuenhagenEventPageScraper()

    override val enrichFromEventPage: (ScrapedEvent, Document) -> ScrapedEvent? = eventPageScraper::enrich
}

val BUERGERHAUS_NEUENHAGEN_LIMITATIONS =
    VenueLimitations(
        EventSource.BUERGERHAUS_NEUENHAGEN,
        AcceptedLimitation(LimitedAspect.EVENT_TYPE, "the site files no category, so the title types the night", verified = "2026-12-13"),
        AcceptedLimitation(LimitedAspect.PRICE, "the pages print no price field, only now and then a line in the text", verified = "2026-12-13"),
        AcceptedLimitation(LimitedAspect.DOORS_TIME, "the pages print a start and an end, never a doors time", verified = "2026-12-13"),
        AcceptedLimitation(LimitedAspect.GENRE, "the site names no genre", verified = "2026-12-13"),
        AcceptedLimitation(
            LimitedAspect.PROMOTERS,
            "the house runs many nights itself: `Veranstalter Gemeinde Neuenhagen bei Berlin/Bürgerhaus`",
            verified = "2026-12-14"
        )
    )
