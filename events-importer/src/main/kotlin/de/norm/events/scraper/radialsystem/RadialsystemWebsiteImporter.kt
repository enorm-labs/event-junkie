package de.norm.events.scraper.radialsystem

import de.norm.events.scraper.AbstractSinglePageWebsiteImporter
import de.norm.events.scraper.AcceptedLimitation
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.LimitedAspect
import de.norm.events.scraper.SecondLanguageListing
import de.norm.events.scraper.SharedPages
import de.norm.events.scraper.VenueLimitations
import org.springframework.stereotype.Component

/**
 * Importer for Radialsystem's calendar, a ProcessWire page rendered on the server with Alpine.js only for the view toggle
 * and the filters. The entry page without a month or year filter lists every published performance from today on. No
 * JSON feed and no JSON-LD exist; the month filter is a page reload with `?year=&month=`.
 *
 * Each performance links one page per production, read once for the price of each date ([SharedPages]). The English
 * calendar under `/en/` translates each row's text, and is read once per run for the second language (#5836). Its language
 * switch carries no `hreflang`, so the URL is the German one with `/de/` swapped for `/en/`. Workshops, a series' resting
 * room and the Berlinale's talent programme drop (EVENT_SCOPE.md §3.2, §3.3), and the days of an exhibition fold into one run.
 *
 * @see RadialsystemOverviewPageScraper for the calendar.
 * @see RadialsystemProductionPageScraper for the production page.
 */
@Component
class RadialsystemWebsiteImporter(
    htmlFetcher: HtmlFetcher
) : AbstractSinglePageWebsiteImporter(htmlFetcher, "Radialsystem", RadialsystemOverviewPageScraper()::scrape) {
    override val eventSource: EventSource = EventSource.RADIALSYSTEM

    override val sharedPages: SharedPages<RadialsystemProduction> =
        SharedPages(
            RadialsystemProductionPageScraper()::scrape,
            RadialsystemProduction::applyTo,
            key = { RadialsystemOverviewPageScraper.productionPage(it.sourceUrl) }
        )

    override val secondLanguage: SecondLanguageListing =
        SecondLanguageListing("en", RadialsystemOverviewPageScraper()::descriptions) { it.replace("/de/", "/en/") }
}

val RADIALSYSTEM_LIMITATIONS =
    VenueLimitations(
        EventSource.RADIALSYSTEM,
        AcceptedLimitation(
            LimitedAspect.ARTISTS,
            "a title names a work and its subtitle a company, an ensemble or a composer alike, so only festival concerts bill acts",
            verified = "2026-12-01"
        ),
        AcceptedLimitation(LimitedAspect.DOORS_TIME, "the calendar prints one start time per performance", verified = "2026-12-01"),
        AcceptedLimitation(LimitedAspect.GENRE, "the venue names a format such as dance or concert, never a style", verified = "2026-12-01"),
        AcceptedLimitation(
            LimitedAspect.PRICE_BOX_OFFICE,
            "one price per category, sold alike online and at the box office",
            verified = "2026-12-01"
        ),
        AcceptedLimitation(LimitedAspect.PROMOTERS, "the venue presents or co-produces every production itself", verified = "2026-12-01")
    )
