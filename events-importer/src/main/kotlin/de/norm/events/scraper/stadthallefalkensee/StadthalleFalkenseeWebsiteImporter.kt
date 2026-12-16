package de.norm.events.scraper.stadthallefalkensee

import de.norm.events.scraper.AbstractSinglePageWebsiteImporter
import de.norm.events.scraper.AcceptedLimitation
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.LimitedAspect
import de.norm.events.scraper.VenueLimitations
import org.springframework.stereotype.Component

/**
 * Website importer for the Stadthalle Falkensee, the town's hall on TYPO3. `/veranstaltungen/` lists the whole programme,
 * about a year ahead, on one page with every field and text inline ([StadthalleFalkenseeOverviewPageScraper]), so the run
 * costs one GET.
 *
 * @see <a href="https://stadthalle-falkensee.de/veranstaltungen/">Stadthalle Falkensee Veranstaltungen</a>
 */
@Component
class StadthalleFalkenseeWebsiteImporter(
    htmlFetcher: HtmlFetcher
) : AbstractSinglePageWebsiteImporter(htmlFetcher, "Stadthalle Falkensee", StadthalleFalkenseeOverviewPageScraper()::scrape) {
    override val eventSource: EventSource = EventSource.STADTHALLE_FALKENSEE
    override val listsWholeProgramme: Boolean = true
}

val STADTHALLE_FALKENSEE_LIMITATIONS =
    VenueLimitations(
        EventSource.STADTHALLE_FALKENSEE,
        AcceptedLimitation(LimitedAspect.EVENT_TYPE, "the site files no category, so the title and the text type the night", verified = "2026-12-16"),
        AcceptedLimitation(LimitedAspect.GENRE, "the site names no genre", verified = "2026-12-16"),
        AcceptedLimitation(LimitedAspect.END_TIME, "the cards print a doors time and a start, never an end", verified = "2026-12-16"),
        AcceptedLimitation(LimitedAspect.PRICE_BOX_OFFICE, "the cards print only the presale price", verified = "2026-12-16"),
        AcceptedLimitation(LimitedAspect.PROMOTERS, "a card links its organiser's site but never names the organiser", verified = "2026-12-16"),
        AcceptedLimitation(
            LimitedAspect.ARTISTS,
            "a card titles the production or the idol a tribute honours; only an organiser link to the act's own site names it",
            verified = "2026-12-16"
        )
    )
