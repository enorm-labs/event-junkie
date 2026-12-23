package de.norm.events.scraper.theaterschiffpotsdam

import de.norm.events.scraper.AbstractSinglePageWebsiteImporter
import de.norm.events.scraper.AcceptedLimitation
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.LimitedAspect
import de.norm.events.scraper.ScrapedField
import de.norm.events.scraper.SharedPages
import de.norm.events.scraper.VenueLimitations
import org.springframework.stereotype.Component

/**
 * Website importer for the Theaterschiff Potsdam, the barge Sturmvogel at the Schiffbauergasse, on WordPress with
 * Elementor. `/spielplan/` lists every showing on one page ([TheaterschiffPotsdamSpielplanScraper]). Each showing's
 * own page adds the text, the credits and the prices, and names the place: a showing at another house is dropped
 * ([TheaterschiffPotsdamProductionPageScraper]).
 *
 * @see <a href="https://www.theaterschiff-potsdam.de/spielplan/">Theaterschiff Potsdam Spielplan</a>
 */
@Component
class TheaterschiffPotsdamWebsiteImporter(
    htmlFetcher: HtmlFetcher
) : AbstractSinglePageWebsiteImporter(htmlFetcher, "Theaterschiff Potsdam", TheaterschiffPotsdamSpielplanScraper()::scrape) {
    override val eventSource: EventSource = EventSource.THEATERSCHIFF_POTSDAM
    override val listsWholeProgramme: Boolean = true

    private val productionPageScraper = TheaterschiffPotsdamProductionPageScraper()

    override val sharedPages: SharedPages<TheaterschiffPotsdamProduction> =
        SharedPages(
            productionPageScraper::scrape,
            { production, event -> production.applyTo(event) },
            pageOwns = setOf(ScrapedField.DESCRIPTION, ScrapedField.PRICES, ScrapedField.ARTISTS)
        )
}

val THEATERSCHIFF_POTSDAM_LIMITATIONS =
    VenueLimitations(
        EventSource.THEATERSCHIFF_POTSDAM,
        AcceptedLimitation(LimitedAspect.GENRE, "the site names no genre", verified = "2026-12-23"),
        AcceptedLimitation(LimitedAspect.END_TIME, "the site prints no end time", verified = "2026-12-23"),
        AcceptedLimitation(LimitedAspect.PROMOTERS, "the house produces its own programme and names no promoter", verified = "2026-12-23")
    )
