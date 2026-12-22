package de.norm.events.scraper.berlinerensemble

import de.norm.events.scraper.AbstractSinglePageWebsiteImporter
import de.norm.events.scraper.AcceptedLimitation
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.LimitedAspect
import de.norm.events.scraper.ScrapedField
import de.norm.events.scraper.SecondLanguagePage
import de.norm.events.scraper.SharedPages
import de.norm.events.scraper.VenueLimitations
import org.jsoup.nodes.Document
import org.springframework.stereotype.Component

/**
 * Website importer for the Berliner Ensemble, a Drupal site. The Spielplan (`/spielplan`) shows
 * about thirty performances and links the next ones as `Mehr laden` (`?page=1`), about seven weeks
 * in all. Each production page is read once for the text, the image and the cast, and its English
 * page for the translation. `robots.txt` disallows only Drupal's admin, user and search paths.
 *
 * @see BerlinerEnsembleSpielplanScraper for the listing.
 * @see BerlinerEnsembleProductionPageScraper for the production page.
 * @see <a href="https://www.berliner-ensemble.de/spielplan">Berliner Ensemble Spielplan</a>
 */
@Component
class BerlinerEnsembleWebsiteImporter(
    htmlFetcher: HtmlFetcher
) : AbstractSinglePageWebsiteImporter(htmlFetcher, "Berliner Ensemble", BerlinerEnsembleSpielplanScraper()::scrape) {
    override val eventSource: EventSource = EventSource.BERLINER_ENSEMBLE

    override val listsWholeProgramme: Boolean = true

    override val maxListingPages: Int = 12

    override fun nextListingPage(
        document: Document,
        url: String
    ): String? = document.selectFirst(".s-js-search-pager a[href]")?.absUrl("href")?.takeIf { it.isNotBlank() }

    private val productionPageScraper = BerlinerEnsembleProductionPageScraper()

    override val sharedPages: SharedPages<BerlinerEnsembleProduction> =
        SharedPages(
            productionPageScraper::scrape,
            BerlinerEnsembleProduction::applyTo,
            pageOwns = setOf(ScrapedField.DESCRIPTION, ScrapedField.IMAGE, ScrapedField.ARTISTS),
            secondLanguage = SecondLanguagePage("en", productionPageScraper::description)
        )
}

val BERLINER_ENSEMBLE_LIMITATIONS =
    VenueLimitations(
        EventSource.BERLINER_ENSEMBLE,
        AcceptedLimitation(LimitedAspect.DOORS_TIME, "the site states one start time per performance", verified = "2026-12-21"),
        AcceptedLimitation(LimitedAspect.PRICE, "most performances name a seat category, not an amount", verified = "2026-12-21"),
        AcceptedLimitation(LimitedAspect.TICKET_URL, "a sold-out performance links no shop", verified = "2026-12-21"),
        AcceptedLimitation(LimitedAspect.ARTISTS, "a play bills its author, and its cast are actors on the production page", verified = "2026-12-22"),
        AcceptedLimitation(LimitedAspect.GENRE, "the site names no genre", verified = "2026-12-21"),
        AcceptedLimitation(LimitedAspect.PROMOTERS, "the house produces its own programme", verified = "2026-12-21")
    )
