package de.norm.events.scraper.zitaclub

import de.norm.events.scraper.AbstractJsonApiImporter
import de.norm.events.scraper.AcceptedLimitation
import de.norm.events.scraper.ApiClient
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.JsonEventPages
import de.norm.events.scraper.LimitedAspect
import de.norm.events.scraper.VenueLimitations
import org.springframework.stereotype.Component
import java.net.URI

/**
 * Website importer for the Zita Club & Bar, a WordPress site with the Events Manager plugin. It
 * reads the plugin's `/events.ics` feed, every upcoming night in one response, then each night's
 * own page for its tags, ticket link and price, which the feed leaves out. The query string
 * matters: the bare feed is served from the WP-Optimize page cache, and a request with parameters
 * bypasses it. The configured URL stays the home page, the venue's real entry point.
 *
 * @see ZitaClubCalendarScraper for the feed.
 * @see ZitaClubEventPageScraper for the event pages.
 */
@Component
class ZitaClubWebsiteImporter(
    apiClient: ApiClient,
    htmlFetcher: HtmlFetcher
) : AbstractJsonApiImporter(apiClient, "Zita Club", { feed, _ -> ZitaClubCalendarScraper().scrape(feed) }) {
    override val eventSource: EventSource = EventSource.ZITA_CLUB
    override val listsWholeProgramme: Boolean = true

    override fun requestUrl(url: String): String = URI(url).resolve(FEED_PATH).toString()

    private val eventPageScraper = ZitaClubEventPageScraper()
    override val eventPages: JsonEventPages = JsonEventPages(htmlFetcher::fetchDocument) { event, document -> eventPageScraper.enrich(event, document) }

    private companion object {
        const val FEED_PATH = "/events.ics?scope=future"
    }
}

val ZITA_CLUB_LIMITATIONS =
    VenueLimitations(
        EventSource.ZITA_CLUB,
        AcceptedLimitation(LimitedAspect.ARTISTS, "the DJs appear only in the prose, and a house night names none", verified = "2026-10-17"),
        AcceptedLimitation(LimitedAspect.DOORS_TIME, "the site publishes one time per night", verified = "2026-10-17"),
        AcceptedLimitation(
            LimitedAspect.EVENT_TYPE,
            "the site names no category, so every night is a party unless its title says otherwise",
            verified = "2026-10-17"
        ),
        AcceptedLimitation(LimitedAspect.GENRE, "a night whose page carries no tags names no style", verified = "2026-10-17"),
        AcceptedLimitation(LimitedAspect.PRICE, "the price field is left empty on some nights", verified = "2026-10-17"),
        AcceptedLimitation(LimitedAspect.PROMOTERS, "an outside promoter is named only in the prose", verified = "2026-10-17"),
        AcceptedLimitation(LimitedAspect.SOLD_OUT, "the site marks no night sold out", verified = "2026-10-17"),
        AcceptedLimitation(LimitedAspect.CANCELLATION, "the site marks no night cancelled or moved", verified = "2026-10-17")
    )
