package de.norm.events.scraper.gutenberg100

import de.norm.events.scraper.AbstractSinglePageWebsiteImporter
import de.norm.events.scraper.AcceptedLimitation
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.LimitedAspect
import de.norm.events.scraper.VenueLimitations
import org.springframework.stereotype.Component

/**
 * Website importer for Gutenberg100, an IONOS site builder page with no API. The home page shows the whole programme as a
 * column of flyers, about six weeks of nights ([Gutenberg100OverviewPageScraper]).
 *
 * The `Event Kalender` page embeds a Tockify calendar with times and texts, but Tockify's `robots.txt` disallows its
 * `/api/` for every agent, and its agenda page renders in the browser. The home page's captions are the readable copy.
 * The bar holds one night a date and the site has no page per night, so the date is the night's identity.
 *
 * @see <a href="https://www.gutenberg100.de/">Gutenberg100</a>
 */
@Component
class Gutenberg100WebsiteImporter(
    htmlFetcher: HtmlFetcher
) : AbstractSinglePageWebsiteImporter(htmlFetcher, "the Gutenberg100 home page", Gutenberg100OverviewPageScraper()::scrape) {
    override val eventSource: EventSource = EventSource.GUTENBERG100
    override val listsWholeProgramme: Boolean = true
}

val GUTENBERG100_LIMITATIONS =
    VenueLimitations(
        EventSource.GUTENBERG100,
        AcceptedLimitation(LimitedAspect.SUBTITLE, "a flyer caption is a date and a name, nothing more", verified = "2026-12-13"),
        AcceptedLimitation(LimitedAspect.DESCRIPTION, "the home page prints a flyer and its caption per night, no text about it", verified = "2026-12-13"),
        AcceptedLimitation(LimitedAspect.START_TIME, "the captions print no time; the bar opens at 20:00 on its three nights", verified = "2026-12-13"),
        AcceptedLimitation(LimitedAspect.DOORS_TIME, "the captions print no time", verified = "2026-12-13"),
        AcceptedLimitation(LimitedAspect.END_TIME, "the captions print no time", verified = "2026-12-13"),
        AcceptedLimitation(LimitedAspect.GENRE, "the captions name no style", verified = "2026-12-13"),
        AcceptedLimitation(
            LimitedAspect.ARTISTS,
            "a karaoke night bills only its host, and some DJ nights name the DJ without a dj or mit before the name",
            verified = "2026-12-13"
        ),
        AcceptedLimitation(LimitedAspect.TICKET_URL, "the bar sells no tickets and links no ticket shop", verified = "2026-12-13"),
        AcceptedLimitation(LimitedAspect.PRICE, "the site says many nights are free but prints no price per night", verified = "2026-12-13"),
        AcceptedLimitation(LimitedAspect.PROMOTERS, "the site credits no promoter", verified = "2026-12-13"),
        AcceptedLimitation(LimitedAspect.SOLD_OUT, "the site states no ticket status", verified = "2026-12-13"),
        AcceptedLimitation(LimitedAspect.CANCELLATION, "the site has no status field, so a cancelled night can only disappear", verified = "2026-12-13"),
        AcceptedLimitation(
            LimitedAspect.PER_EVENT_PAGE,
            "the site publishes no page per night, so every night points at the home page",
            verified = "2026-12-13"
        )
    )
