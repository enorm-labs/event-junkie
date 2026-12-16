package de.norm.events.scraper.theaterschiffpotsdam

import de.norm.events.common.BERLIN
import de.norm.events.scraper.AbstractSinglePageWebsiteImporter
import de.norm.events.scraper.AcceptedLimitation
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.LimitedAspect
import de.norm.events.scraper.ScrapedField
import de.norm.events.scraper.SharedPages
import de.norm.events.scraper.VenueLimitations
import de.norm.events.scraper.blankToNull
import org.jsoup.nodes.Document
import org.springframework.stereotype.Component
import java.time.Clock

/**
 * Website importer for the Theaterschiff Potsdam, the barge Sturmvogel at the Schiffbauergasse, on WordPress with the
 * Oxygen builder. `/spielplan-tickets/` lists ten dates a page and links the next (`/page/2/`)
 * ([TheaterschiffPotsdamSpielplanScraper]). Each production's page, shared by its run, adds the text, the credits,
 * the prices and the doors, and names the place: a run at another house is dropped
 * ([TheaterschiffPotsdamProductionPageScraper]).
 *
 * @see <a href="https://www.theaterschiff-potsdam.de/spielplan-tickets/">Theaterschiff Potsdam Spielplan</a>
 */
@Component
class TheaterschiffPotsdamWebsiteImporter(
    htmlFetcher: HtmlFetcher,
    /** Clock for the scraper's weekday-based year inference; override in tests. */
    clock: Clock = Clock.system(BERLIN)
) : AbstractSinglePageWebsiteImporter(htmlFetcher, "Theaterschiff Potsdam", TheaterschiffPotsdamSpielplanScraper(clock)::scrape) {
    override val eventSource: EventSource = EventSource.THEATERSCHIFF_POTSDAM
    override val listsWholeProgramme: Boolean = true
    override val maxListingPages: Int = MAX_PAGES

    private val productionPageScraper = TheaterschiffPotsdamProductionPageScraper()

    override val sharedPages: SharedPages<TheaterschiffPotsdamProduction> =
        SharedPages(
            productionPageScraper::scrape,
            { production, event -> production.applyTo(event) },
            pageOwns = setOf(ScrapedField.DESCRIPTION, ScrapedField.PRICES, ScrapedField.ARTISTS)
        )

    override fun nextListingPage(
        document: Document,
        url: String
    ): String? =
        document
            .selectFirst(NEXT_PAGE)
            ?.absUrl("href")
            ?.blankToNull()

    private companion object {
        const val NEXT_PAGE = "a.next.page-numbers[href]"

        /** A runaway guard; the list ran to two pages. */
        const val MAX_PAGES = 6
    }
}

val THEATERSCHIFF_POTSDAM_LIMITATIONS =
    VenueLimitations(
        EventSource.THEATERSCHIFF_POTSDAM,
        AcceptedLimitation(LimitedAspect.GENRE, "the site names no genre", verified = "2026-12-16"),
        AcceptedLimitation(LimitedAspect.END_TIME, "the site prints no end time", verified = "2026-12-16"),
        AcceptedLimitation(LimitedAspect.PROMOTERS, "the house produces its own programme and names no promoter", verified = "2026-12-16")
    )
