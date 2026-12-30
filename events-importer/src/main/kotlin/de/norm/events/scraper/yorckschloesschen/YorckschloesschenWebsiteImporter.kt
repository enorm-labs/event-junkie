package de.norm.events.scraper.yorckschloesschen

import de.norm.events.common.BERLIN
import de.norm.events.scraper.AbstractSinglePageWebsiteImporter
import de.norm.events.scraper.AcceptedLimitation
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.LimitedAspect
import de.norm.events.scraper.VenueLimitations
import org.springframework.stereotype.Component
import java.time.Clock

/**
 * Website importer for the Yorckschlösschen, a Jimdo site. The live-music page lists the whole programme, about two
 * months, as plain HTML ([YorckschloesschenOverviewPageScraper]). Jimdo offers no feed of it.
 *
 * The pub holds one concert a night and the site has no page per night, so the date is the night's identity.
 * `robots.txt` asks for 5 seconds between requests, and the importer makes one.
 *
 * @see <a href="https://www.yorckschloesschen.de/livemusik/">Yorckschlösschen live music</a>
 */
@Component
class YorckschloesschenWebsiteImporter(
    htmlFetcher: HtmlFetcher,
    clock: Clock = Clock.system(BERLIN)
) : AbstractSinglePageWebsiteImporter(htmlFetcher, "the Yorckschlösschen live-music page", YorckschloesschenOverviewPageScraper(clock)::scrape) {
    override val eventSource: EventSource = EventSource.YORCKSCHLOESSCHEN
    override val listsWholeProgramme: Boolean = true
}

val YORCKSCHLOESSCHEN_LIMITATIONS =
    VenueLimitations(
        EventSource.YORCKSCHLOESSCHEN,
        AcceptedLimitation(LimitedAspect.DESCRIPTION, "the site prints no text about a night beyond its act and style", verified = "2026-12-30"),
        AcceptedLimitation(LimitedAspect.DOORS_TIME, "the site prints one start time per night", verified = "2026-12-30"),
        AcceptedLimitation(LimitedAspect.END_TIME, "the site prints no end time", verified = "2026-12-30"),
        AcceptedLimitation(LimitedAspect.PRICE, "entry is free and the band passes the hat", verified = "2026-12-30"),
        AcceptedLimitation(LimitedAspect.TICKET_URL, "the venue takes reservations by phone and form and sells no tickets", verified = "2026-12-30"),
        AcceptedLimitation(LimitedAspect.PROMOTERS, "the venue books every night itself", verified = "2026-12-30"),
        AcceptedLimitation(LimitedAspect.SOLD_OUT, "the site states no ticket status", verified = "2026-12-30"),
        AcceptedLimitation(LimitedAspect.CANCELLATION, "the site has no status field, so a cancelled night can only disappear", verified = "2026-12-30"),
        AcceptedLimitation(
            LimitedAspect.PER_EVENT_PAGE,
            "the site publishes no page per night, so every night points at the live-music page",
            verified = "2026-12-30"
        )
    )
