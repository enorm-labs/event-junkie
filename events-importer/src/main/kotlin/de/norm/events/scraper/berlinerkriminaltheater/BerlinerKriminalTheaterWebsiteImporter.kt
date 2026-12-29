package de.norm.events.scraper.berlinerkriminaltheater

import de.norm.events.event.SpokenLanguage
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
 * Website importer for the Berliner Kriminal Theater in the Umspannwerk Ost, a WordPress site on the Understrap theme.
 * `/spielplan/` lists every performance on one page, more than a year ahead ([BerlinerKriminalTheaterSpielplanScraper]).
 * Each production's page is read once for its text and applied to every performance of it, about 20 pages a run
 * ([BerlinerKriminalTheaterProductionPageScraper]).
 *
 * The REST API at `/wp-json/` exposes no event type: the productions are not a public post type, so the HTML is the
 * source. `robots.txt` disallows only a theme folder, which no page here reads.
 *
 * @see <a href="https://www.kriminaltheater.de/spielplan/">Berliner Kriminal Theater Spielplan</a>
 */
@Component
class BerlinerKriminalTheaterWebsiteImporter(
    htmlFetcher: HtmlFetcher
) : AbstractSinglePageWebsiteImporter(htmlFetcher, "Berliner Kriminal Theater", BerlinerKriminalTheaterSpielplanScraper()::scrape) {
    override val eventSource: EventSource = EventSource.BERLINER_KRIMINAL_THEATER
    override val listsWholeProgramme: Boolean = true

    override val sharedPages: SharedPages<String> =
        SharedPages(
            BerlinerKriminalTheaterProductionPageScraper()::scrape,
            { text, event -> event.copy(description = text) },
            pageOwns = setOf(ScrapedField.DESCRIPTION)
        )
}

val BERLINER_KRIMINAL_THEATER_LIMITATIONS =
    VenueLimitations(
        EventSource.BERLINER_KRIMINAL_THEATER,
        AcceptedLimitation(LimitedAspect.DOORS_TIME, "the site states one start time per performance", verified = "2026-12-29"),
        AcceptedLimitation(LimitedAspect.END_TIME, "the site states a running time on some production pages and never an end time", verified = "2026-12-29"),
        AcceptedLimitation(LimitedAspect.PRICE, "the site prints no prices, which only the ComfortTicket shop shows", verified = "2026-12-29"),
        AcceptedLimitation(
            LimitedAspect.ARTISTS,
            "a production names its cast per production, not per performance, with alternating roles",
            verified = "2026-12-29"
        ),
        AcceptedLimitation(LimitedAspect.GENRE, "the house plays crime theatre and names no music genre", verified = "2026-12-29"),
        AcceptedLimitation(LimitedAspect.PROMOTERS, "the house produces its own programme and names no promoter", verified = "2026-12-29"),
        AcceptedLimitation(LimitedAspect.PER_EVENT_PAGE, "the site has one page per production, shared by all its performances", verified = "2026-12-29"),
        houseLanguage = SpokenLanguage.GERMAN
    )
