package de.norm.events.scraper.labsaal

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
 * Website importer for the LabSaal, a WordPress site with the Modern Events Calendar plugin. The
 * `/events/` agenda shows about a month, and its JSON-LD adds the UTC offset to each printed
 * time (`19:00` printed, `21:00+02:00` in the block). The plugin's iCalendar feed (`/?mec-ical-feed=1`)
 * carries the whole upcoming programme with the printed wall-clock times, its categories,
 * description and poster, so the importer reads that, then each night's own page for its `Preise`
 * line, which the feed leaves out. A failed page keeps the row as the feed built it. The REST
 * collection `mec-events` has no dates. The configured URL stays the agenda; the feed is resolved
 * against its host.
 *
 * @see LabsaalCalendarScraper for the feed.
 * @see LabsaalEventPageScraper for the event pages.
 * @see <a href="https://labsaal.de/events/">LabSaal Events</a>
 */
@Component
class LabsaalWebsiteImporter(
    apiClient: ApiClient,
    htmlFetcher: HtmlFetcher
) : AbstractJsonApiImporter(apiClient, "LabSaal", { feed, _ -> LabsaalCalendarScraper().scrape(feed) }) {
    override val eventSource: EventSource = EventSource.LABSAAL
    override val listsWholeProgramme: Boolean = true

    override fun requestUrl(url: String): String = URI(url).resolve(FEED_PATH).toString()

    private val eventPageScraper = LabsaalEventPageScraper()
    override val eventPages: JsonEventPages = JsonEventPages(htmlFetcher::fetchDocument) { event, document -> eventPageScraper.enrich(event, document) }

    private companion object {
        const val FEED_PATH = "/?mec-ical-feed=1"
    }
}

val LABSAAL_LIMITATIONS =
    VenueLimitations(
        EventSource.LABSAAL,
        AcceptedLimitation(
            LimitedAspect.EVENT_TYPE,
            "the venue names no format, so the type comes from words in the title and description, and a night without one is typed other",
            verified = "2026-10-17"
        ),
        AcceptedLimitation(
            LimitedAspect.ARTISTS,
            "the feed has no line-up field, so only a concert title's act after `mit`, before `erstmals im LabSaal` " +
                "or as capitalised words after a dash is billed",
            verified = "2026-11-27"
        ),
        AcceptedLimitation(LimitedAspect.GENRE, "the feed names no style", verified = "2026-10-17"),
        AcceptedLimitation(LimitedAspect.PRICE, "the event page prints price tiers with no label, kept as the note", verified = "2026-11-09"),
        AcceptedLimitation(LimitedAspect.DOORS_TIME, "a doors time appears only in the prose of a few nights", verified = "2026-10-17"),
        AcceptedLimitation(
            LimitedAspect.END_TIME,
            "the feed fills an end for every night, also where the site hides it, so no end is taken",
            verified = "2026-10-17"
        ),
        AcceptedLimitation(
            LimitedAspect.END_DATE,
            "the feed fills an end for every night, also where the site hides it, so no end is taken",
            verified = "2026-10-17"
        ),
        AcceptedLimitation(LimitedAspect.PROMOTERS, "an outside organiser is named only in the prose", verified = "2026-10-17"),
        AcceptedLimitation(LimitedAspect.SOLD_OUT, "the feed marks no night sold out", verified = "2026-10-17"),
        AcceptedLimitation(LimitedAspect.CANCELLATION, "the feed marks no night cancelled or moved", verified = "2026-10-17"),
        AcceptedLimitation(
            LimitedAspect.TICKET_URL,
            "most nights link a band's site, a video or nothing; only some name a ticket shop in the text",
            verified = "2026-12-10"
        )
    )
