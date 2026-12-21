package de.norm.events.scraper.chamaeleon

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
 * Website importer for the Chamäleon, a WordPress site. The Spielplan (`/de/spielplan/`) is one
 * page with every performance, about eight months ahead. Each show page is read once for the text
 * and the key visual, and its English page for the translation. `robots.txt` disallows only the
 * admin paths.
 *
 * @see ChamaeleonSpielplanScraper for the listing and the runs.
 * @see ChamaeleonShowPageScraper for the show page.
 * @see <a href="https://chamaeleonberlin.com/de/spielplan/">Chamäleon Spielplan</a>
 */
@Component
class ChamaeleonWebsiteImporter(
    htmlFetcher: HtmlFetcher
) : AbstractSinglePageWebsiteImporter(htmlFetcher, "Chamäleon", ChamaeleonSpielplanScraper()::scrape) {
    override val eventSource: EventSource = EventSource.CHAMAELEON

    override val listsWholeProgramme: Boolean = true

    private val showPageScraper = ChamaeleonShowPageScraper()

    override val sharedPages: SharedPages<ChamaeleonShow> =
        SharedPages(
            showPageScraper::scrape,
            ChamaeleonShow::applyTo,
            pageOwns = setOf(ScrapedField.DESCRIPTION, ScrapedField.IMAGE),
            secondLanguage = SecondLanguagePage("en", showPageScraper::description)
        )
}

val CHAMAELEON_LIMITATIONS =
    VenueLimitations(
        EventSource.CHAMAELEON,
        AcceptedLimitation(LimitedAspect.DOORS_TIME, "the site states one start time per performance", verified = "2026-12-21"),
        AcceptedLimitation(LimitedAspect.START_TIME, "a run plays at several times a week, so its row has no single start", verified = "2026-12-21"),
        AcceptedLimitation(LimitedAspect.END_TIME, "a show page gives a running time, not an end", verified = "2026-12-21"),
        AcceptedLimitation(LimitedAspect.PRICE, "a run's lowest price changes from one performance to the next", verified = "2026-12-21"),
        AcceptedLimitation(LimitedAspect.TICKET_URL, "a run's row stands for many performances, each with its own shop link", verified = "2026-12-21"),
        AcceptedLimitation(LimitedAspect.ARTISTS, "a show names its company, and its acrobats only in the credits text", verified = "2026-12-21"),
        AcceptedLimitation(LimitedAspect.GENRE, "the site calls every show contemporary circus and names no genre", verified = "2026-12-21"),
        AcceptedLimitation(LimitedAspect.PROMOTERS, "the house co-produces with the visiting company and names it as the subtitle", verified = "2026-12-21")
    )
