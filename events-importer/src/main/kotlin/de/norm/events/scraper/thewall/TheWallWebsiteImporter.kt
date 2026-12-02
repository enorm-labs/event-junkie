package de.norm.events.scraper.thewall

import de.norm.events.scraper.AbstractSinglePageWebsiteImporter
import de.norm.events.scraper.AcceptedLimitation
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.LimitedAspect
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.SharedPages
import de.norm.events.scraper.VenueLimitations
import org.jsoup.nodes.Document
import org.springframework.stereotype.Component

/**
 * Website importer for The Wall Comedy Club in Friedrichshain, whose site is a Spotagig tenant.
 *
 * `/venues/thewallcomedy/events/` shows twelve shows. Its "Show more" button loads the next twelve
 * from an HTMX partial, `/venues/<uuid>/partials/events/?page=N`, named in its `hx-get`. Each
 * partial names the next in the same way, and the last names none, so the walk reads them all:
 * about four pages, three months. The pages carry no event detail beyond the JSON-LD.
 *
 * The JSON-LD description is one run of text, so each event page is read for the same text with its
 * paragraphs (#4778). The dates of one show share their text, so one page is read per distinct text:
 * about ten pages for 27 events. A failed page flags its rows, and the upsert keeps their stored text.
 * The comedians a page names are billed; the JSON-LD text is part of the key, so each line-up is its own page.
 *
 * @see TheWallEventsPageScraper for the field mapping.
 * @see <a href="https://thewallcomedy.com/venues/thewallcomedy/events/">The Wall Comedy Club events</a>
 */
@Component
class TheWallWebsiteImporter(
    htmlFetcher: HtmlFetcher
) : AbstractSinglePageWebsiteImporter(htmlFetcher, "The Wall Comedy Club", TheWallEventsPageScraper()::scrape) {
    override val eventSource: EventSource = EventSource.THE_WALL
    override val maxListingPages: Int = MAX_PAGES
    override val sharedPages: SharedPages<TheWallEventPage> =
        SharedPages(TheWallEventPageScraper()::page, ::withPage, key = { it.description ?: it.sourceUrl })

    /** [event] with the page's paragraphs, billing the comedians the page names. */
    private fun withPage(
        page: TheWallEventPage,
        event: ScrapedEvent
    ): ScrapedEvent = event.copy(description = page.description, artists = page.comedians.map { ScrapedArtist(it) }.ifEmpty { event.artists })

    /** The "Show more" button's partial, or null on the last page. */
    override fun nextListingPage(
        document: Document,
        url: String
    ): String? = document.selectFirst(NEXT_PARTIAL_SELECTOR)?.absUrl("hx-get")?.takeIf { it.isNotEmpty() }

    private companion object {
        /** A runaway guard on the page walk; the programme runs to four pages. */
        const val MAX_PAGES = 10

        const val NEXT_PARTIAL_SELECTOR = "[hx-get*=/partials/events/]"
    }
}

val THE_WALL_LIMITATIONS =
    VenueLimitations(
        EventSource.THE_WALL,
        AcceptedLimitation(
            LimitedAspect.DOORS_TIME,
            "each producer states one time per show, doors for some and the start for others",
            verified = "2026-10-03"
        ),
        AcceptedLimitation(LimitedAspect.PRICE, "most shows are pay-what-you-want, and a fixed price appears only in the prose", verified = "2026-10-03"),
        AcceptedLimitation(
            LimitedAspect.TICKET_URL,
            "reservations run through the club's own Spotagig pages, which the event page is",
            verified = "2026-10-03"
        ),
        AcceptedLimitation(
            LimitedAspect.ARTISTS,
            "most showcases name no comedians, and a headliner appears only in the title",
            verified = "2026-12-02"
        ),
        AcceptedLimitation(
            LimitedAspect.PROMOTERS,
            "the club produces most shows itself, and only a guest producer is named apart from it",
            verified = "2026-10-14"
        ),
        AcceptedLimitation(LimitedAspect.GENRE, "the club names no genre", verified = "2026-10-13")
    )
