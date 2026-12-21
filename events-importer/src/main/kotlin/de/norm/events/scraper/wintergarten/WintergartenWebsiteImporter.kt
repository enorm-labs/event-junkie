package de.norm.events.scraper.wintergarten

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
 * Website importer for the Wintergarten Varieté, a WordPress site. The Spielplan (`/spielplan/`) is
 * one page with every performance, about seven months ahead. Each show page is read once, for the
 * text, the key visual and a run's season. A row whose name matches no show page shares the
 * Spielplan as its page, which yields nothing. `robots.txt` disallows nothing.
 *
 * @see WintergartenSpielplanScraper for the listing and the runs.
 * @see WintergartenShowPageScraper for the show page.
 * @see <a href="https://wintergarten-berlin.de/spielplan/">Wintergarten Spielplan</a>
 */
@Component
class WintergartenWebsiteImporter(
    htmlFetcher: HtmlFetcher
) : AbstractSinglePageWebsiteImporter(htmlFetcher, "Wintergarten Varieté", WintergartenSpielplanScraper()::scrape) {
    override val eventSource: EventSource = EventSource.WINTERGARTEN

    override val listsWholeProgramme: Boolean = true

    override val sharedPages: SharedPages<WintergartenShow> =
        SharedPages(
            WintergartenShowPageScraper()::scrape,
            WintergartenShow::applyTo,
            pageOwns = setOf(ScrapedField.DESCRIPTION, ScrapedField.IMAGE, ScrapedField.RUN_DATES)
        )
}

val WINTERGARTEN_LIMITATIONS =
    VenueLimitations(
        EventSource.WINTERGARTEN,
        AcceptedLimitation(LimitedAspect.DOORS_TIME, "the site states one start time per performance", verified = "2026-12-21"),
        AcceptedLimitation(LimitedAspect.START_TIME, "a run plays at several times a week, so its row has no single start", verified = "2026-12-21"),
        AcceptedLimitation(LimitedAspect.END_TIME, "a show page gives a running time in words, not an end", verified = "2026-12-21"),
        AcceptedLimitation(LimitedAspect.PRICE, "the Spielplan prints no price, and a show page only a lowest price", verified = "2026-12-21"),
        AcceptedLimitation(LimitedAspect.TICKET_URL, "a run's row stands for many performances, each with its own shop link", verified = "2026-12-21"),
        AcceptedLimitation(LimitedAspect.ARTISTS, "a variety show names its artists only as cards on the show page", verified = "2026-12-21"),
        AcceptedLimitation(LimitedAspect.GENRE, "the site sorts shows into variety and guest shows, never by genre", verified = "2026-12-21"),
        AcceptedLimitation(
            LimitedAspect.PROMOTERS,
            "the house produces its variety shows and names a guest show's producer only in the text",
            verified = "2026-12-21"
        )
    )
