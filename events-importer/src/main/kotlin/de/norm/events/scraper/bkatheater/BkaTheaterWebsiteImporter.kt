package de.norm.events.scraper.bkatheater

import de.norm.events.scraper.AbstractSinglePageWebsiteImporter
import de.norm.events.scraper.AcceptedLimitation
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.LimitedAspect
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.SharedPages
import de.norm.events.scraper.VenueLimitations
import org.springframework.stereotype.Component
import java.time.Duration

/**
 * Website importer for the BKA Theater (Berliner Kabarett Anstalt) at Mehringdamm, a hand-built PHP
 * site. `/spielplan/` lists about 300 performances a year ahead on one page of about 1.2 MB. Each
 * production page (`/prg/<pid>`) is then read once, for its text, the doors rule, free entry and the image, and applied
 * to every performance of the production; a failed page flags its performances, so the upsert keeps
 * the text stored last time.
 *
 * `robots.txt` sets `Crawl-delay: 30`, so the run of about 100 production pages takes about 50 minutes. A forced run fetches
 * every page, so [maxRunDuration] lifts the staleness guard past its 30 minutes (#7354). `robots.txt` also disallows
 * the `/cal.php` calendar export and the listing's `/bilder/cache/` images, so neither is read: the image comes from the
 * production page, and the listing's stays only for a page that fails.
 *
 * @see BkaTheaterSpielplanPageScraper for the listing.
 * @see BkaTheaterProductionPageScraper for the production page.
 * @see <a href="https://www.bka-theater.de/spielplan/">BKA Theater Spielplan</a>
 */
@Component
class BkaTheaterWebsiteImporter(
    htmlFetcher: HtmlFetcher
) : AbstractSinglePageWebsiteImporter(htmlFetcher, "BKA Theater", BkaTheaterSpielplanPageScraper()::scrape) {
    override val eventSource: EventSource = EventSource.BKA_THEATER

    override val maxRunDuration: Duration = Duration.ofMinutes(90)

    override val sharedPages: SharedPages<BkaTheaterProduction> = SharedPages(BkaTheaterProductionPageScraper()::scrape, ::withProduction)

    private fun withProduction(
        production: BkaTheaterProduction,
        event: ScrapedEvent
    ): ScrapedEvent =
        event.copy(
            description = production.description,
            doorsTime = production.doorsLead?.let { lead -> event.startTime?.minus(lead) },
            free = event.free || production.free,
            imageUrl = production.imageUrl ?: event.imageUrl
        )
}

val BKA_THEATER_LIMITATIONS =
    VenueLimitations(
        EventSource.BKA_THEATER,
        AcceptedLimitation(LimitedAspect.PRICE_PRESALE, "the listing carries the shop price for its next 30 performances only", verified = "2026-10-16"),
        AcceptedLimitation(LimitedAspect.PRICE_BOX_OFFICE, "the site states no box-office price", verified = "2026-10-16"),
        AcceptedLimitation(LimitedAspect.ARTISTS, "a production billed without an act names its cast only in prose", verified = "2026-10-16"),
        AcceptedLimitation(LimitedAspect.PROMOTERS, "the site names no presenter per performance", verified = "2026-10-16"),
        AcceptedLimitation(LimitedAspect.PER_EVENT_PAGE, "the site has one page per production, shared by all its performances", verified = "2026-10-16")
    )
