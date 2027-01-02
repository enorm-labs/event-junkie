package de.norm.events.scraper.surprise

import de.norm.events.scraper.AbstractSinglePageWebsiteImporter
import de.norm.events.scraper.AcceptedLimitation
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.LimitedAspect
import de.norm.events.scraper.VenueLimitations
import org.springframework.stereotype.Component

/**
 * Website importer for Surprise Club, a hand-built PHP site. `events-programs.php` lists the
 * coming nights, usually a weekend's two, on one page with no API behind it ([SurpriseOverviewPageScraper]).
 *
 * The club holds one night a date, so the date is the night's identity, not the slug of its own page.
 *
 * @see <a href="https://surprise-berlin.de/events-programs.php">Surprise Club events</a>
 */
@Component
class SurpriseWebsiteImporter(
    htmlFetcher: HtmlFetcher
) : AbstractSinglePageWebsiteImporter(htmlFetcher, "the Surprise Club events page", SurpriseOverviewPageScraper()::scrape) {
    override val eventSource: EventSource = EventSource.SURPRISE
}

val SURPRISE_LIMITATIONS =
    VenueLimitations(
        EventSource.SURPRISE,
        AcceptedLimitation(LimitedAspect.SUBTITLE, "each night has one title line", verified = "2026-12-26"),
        AcceptedLimitation(LimitedAspect.EVENT_TYPE, "the site names no category; every night is a party", verified = "2026-12-26"),
        AcceptedLimitation(LimitedAspect.START_TIME, "the page prints only the opening hours, read as the doors time", verified = "2026-12-26"),
        AcceptedLimitation(LimitedAspect.PRICE, "some nights print no entry price", verified = "2027-01-02"),
        AcceptedLimitation(LimitedAspect.PRICE_PRESALE, "the page prints only the entry at the door", verified = "2026-12-26"),
        AcceptedLimitation(
            LimitedAspect.TICKET_URL,
            "the club sells entry at the door; only a special night such as new year's eve links a ticket shop",
            verified = "2026-12-26"
        ),
        AcceptedLimitation(
            LimitedAspect.GENRE,
            "the page names the music styles only in each night's prose, and every night names the same ones; each night takes them",
            verified = "2026-12-26"
        ),
        AcceptedLimitation(LimitedAspect.PROMOTERS, "the site credits no promoter", verified = "2026-12-26"),
        AcceptedLimitation(LimitedAspect.SOLD_OUT, "the site states no ticket status", verified = "2026-12-26"),
        AcceptedLimitation(LimitedAspect.CANCELLATION, "the site has no status field, so a cancelled night can only disappear", verified = "2026-12-26"),
        houseGenre = "Afrobeats, Amapiano, Hip Hop, R&B, Dancehall"
    )
