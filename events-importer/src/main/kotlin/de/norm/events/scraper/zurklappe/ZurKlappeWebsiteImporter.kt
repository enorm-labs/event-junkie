package de.norm.events.scraper.zurklappe

import de.norm.events.event.EventType
import de.norm.events.scraper.AbstractSinglePageWebsiteImporter
import de.norm.events.scraper.AcceptedLimitation
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.LimitedAspect
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.VenueLimitations
import org.springframework.stereotype.Component

/**
 * Website importer for Zur Klappe's Next.js programme page, a custom site on Vercel.
 *
 * `/events` carries every upcoming night in its flight payload, parsed by [ZurKlappeOverviewPageScraper].
 * A night's own page adds only the DJs' profile links ([ZurKlappeEventPageScraper]), so it is fetched
 * only once the night bills a DJ. `robots.txt` disallows `/api/`, which neither page needs. Vercel
 * answers `no-store` with no validators, so every import is a full fetch.
 *
 * @see <a href="https://zurklappe.org/events">Zur Klappe events</a>
 */
@Component
class ZurKlappeWebsiteImporter(
    htmlFetcher: HtmlFetcher
) : AbstractSinglePageWebsiteImporter(htmlFetcher, "Zur Klappe", ZurKlappeOverviewPageScraper()::scrape) {
    override val eventSource: EventSource = EventSource.ZUR_KLAPPE

    override val enrichFromEventPage = ZurKlappeEventPageScraper()::enrich

    override fun hasEventPage(event: ScrapedEvent): Boolean = event.artists.isNotEmpty()
}

val ZUR_KLAPPE_LIMITATIONS =
    VenueLimitations(
        EventSource.ZUR_KLAPPE,
        AcceptedLimitation(
            LimitedAspect.ARTISTS,
            "the DJ list stays empty until the timetable is out, and the title mostly names only the party",
            verified = "2027-01-02"
        ),
        AcceptedLimitation(
            LimitedAspect.DESCRIPTION,
            "the venue leaves each night's description field empty, so the page prints only a title, the times and the DJs",
            verified = "2026-11-15"
        ),
        AcceptedLimitation(LimitedAspect.SUBTITLE, "the site states one title per night and no second line", verified = "2026-09-28"),
        AcceptedLimitation(LimitedAspect.DOORS_TIME, "the site publishes an opening time, not a separate doors time", verified = "2026-09-28"),
        AcceptedLimitation(
            LimitedAspect.GENRE,
            "the site names no style per night, so every club night takes the club's Techno, House default",
            verified = "2026-12-04"
        ),
        AcceptedLimitation(LimitedAspect.PRICE, "the site prints no price for a night", verified = "2026-09-28"),
        AcceptedLimitation(LimitedAspect.PROMOTERS, "the site credits no promoter beside the party name", verified = "2026-09-28"),
        AcceptedLimitation(LimitedAspect.SOLD_OUT, "the site states no ticket status", verified = "2026-09-28"),
        AcceptedLimitation(LimitedAspect.CANCELLATION, "the site has no cancelled marker for a night", verified = "2026-09-30"),
        AcceptedLimitation(
            LimitedAspect.IMAGE,
            "the venue sets no cover image; its only image is a generated title card for link previews",
            verified = "2026-09-30"
        ),
        AcceptedLimitation(
            LimitedAspect.TICKET_URL,
            "the site links no ticket shop for a night, only the club's Resident Advisor profile",
            verified = "2026-12-10"
        ),
        houseGenre = "Techno, House",
        // The club also hosts live performances and art events, which play no techno.
        houseGenreTypes = setOf(EventType.PARTY)
    )
