package de.norm.events.scraper.hansottotheater

import de.norm.events.event.EventStatus
import de.norm.events.scraper.AbstractSinglePageWebsiteImporter
import de.norm.events.scraper.AcceptedLimitation
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.LimitedAspect
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.SharedPages
import de.norm.events.scraper.VenueLimitations
import org.springframework.stereotype.Component

/**
 * Website importer for the Hans Otto Theater in Potsdam, a site on spiritec's CMS. The Monatsplan
 * (`/spielplan/monatsplan/`) lists about seven weeks of performances on one page, with microdata
 * `Event` per row whose start time this importer does not trust.
 *
 * Each performance links its own page, but the page shows the production, so one page per
 * production is read, through the first performance of it: about 25 pages for 70 rows. A failed
 * page flags its performances, so the upsert keeps the text stored last time. The same page marks
 * a cancelled date, so a cancellation is read only for the dates the first performance's page lists.
 *
 * @see HansOttoTheaterSpielplanScraper for the listing.
 * @see HansOttoTheaterProductionPageScraper for the production page.
 * @see <a href="https://www.hansottotheater.de/spielplan/monatsplan/">Hans Otto Theater Monatsplan</a>
 */
@Component
class HansOttoTheaterWebsiteImporter(
    htmlFetcher: HtmlFetcher
) : AbstractSinglePageWebsiteImporter(htmlFetcher, "Hans Otto Theater", HansOttoTheaterSpielplanScraper()::scrape) {
    override val eventSource: EventSource = EventSource.HANS_OTTO_THEATER

    override val sharedPages: SharedPages<HansOttoTheaterProduction> =
        SharedPages(HansOttoTheaterProductionPageScraper()::scrape, ::withProduction, key = ::productionPath)

    private fun withProduction(
        production: HansOttoTheaterProduction,
        event: ScrapedEvent
    ): ScrapedEvent =
        event.copy(
            description = production.description,
            imageUrl = production.imageUrl ?: event.imageUrl,
            status = if (performanceId(event) in production.cancelledPerformanceIds) EventStatus.CANCELLED.name else event.status
        )
}

/** The last path segment of the performance URL, `4166`; the two showings of one row share it. */
private fun performanceId(event: ScrapedEvent): String = event.sourceUrl.trimEnd('/').substringAfterLast('/')

/** The performance URL less its performance id: `/spielplan/monatsplan/die_zauberfloete_2025_26/`. */
internal fun productionPath(event: ScrapedEvent): String = event.sourceUrl.trimEnd('/').substringBeforeLast('/')

val HANS_OTTO_THEATER_LIMITATIONS =
    VenueLimitations(
        EventSource.HANS_OTTO_THEATER,
        AcceptedLimitation(LimitedAspect.DOORS_TIME, "the site states one start time per performance", verified = "2026-12-14"),
        AcceptedLimitation(
            LimitedAspect.PRICE,
            "the site prints a price class letter for most performances and a figure only for special nights",
            verified = "2026-12-14"
        ),
        AcceptedLimitation(
            LimitedAspect.PRICE_PRESALE,
            "the site prints a price class letter for most performances and a figure only for special nights",
            verified = "2026-12-14"
        ),
        AcceptedLimitation(
            LimitedAspect.PRICE_BOX_OFFICE,
            "the site prints a price class letter for most performances and a figure only for special nights",
            verified = "2026-12-14"
        ),
        AcceptedLimitation(
            LimitedAspect.ARTISTS,
            "a play bills its author, and the cast of the house ensemble is on the production page only",
            verified = "2026-12-14"
        ),
        AcceptedLimitation(LimitedAspect.GENRE, "the site names no genre", verified = "2026-12-14"),
        AcceptedLimitation(LimitedAspect.PROMOTERS, "the house produces its own programme and names a guest company only in the text", verified = "2026-12-14")
    )
