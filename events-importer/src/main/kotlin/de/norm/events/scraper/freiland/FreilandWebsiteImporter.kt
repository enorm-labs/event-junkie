package de.norm.events.scraper.freiland

import de.norm.events.common.BERLIN
import de.norm.events.scraper.AbstractSinglePageWebsiteImporter
import de.norm.events.scraper.AcceptedLimitation
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.LimitedAspect
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.ScrapedField
import de.norm.events.scraper.SharedPages
import de.norm.events.scraper.VenueLimitations
import org.springframework.stereotype.Component
import java.time.Clock

/**
 * Website importer for the freiLand in Potsdam, a Laravel site with an Inertia front end.
 *
 * `/de/events` carries every upcoming date in its page payload ([FreilandListingPageScraper]), about a hundred a year
 * ahead, mostly the dates of a dozen series. The poster is only on a date's own page ([FreilandEventPageScraper]),
 * and the dates of one series share it, so the run reads one page per series ([sharedPages]).
 *
 * Not read: the `/de/events/ics` feed carries the same dates with no house, category or text. The `/en/` pages
 * repeat the German text.
 *
 * @see <a href="https://www.freiland-potsdam.de/de/events">freiLand Eventkalender</a>
 */
@Component
class FreilandWebsiteImporter(
    htmlFetcher: HtmlFetcher,
    clock: Clock = Clock.system(BERLIN)
) : AbstractSinglePageWebsiteImporter(htmlFetcher, "freiLand", FreilandListingPageScraper(clock)::scrape) {
    override val eventSource: EventSource = EventSource.FREILAND
    override val listsWholeProgramme: Boolean = true

    override val sharedPages: SharedPages<FreilandEventPage> =
        SharedPages(
            FreilandEventPageScraper()::scrape,
            { page, event -> event.copy(imageUrl = page.imageUrl) },
            pageOwns = setOf(ScrapedField.IMAGE),
            key = ::seriesOf
        )
}

/** The series a date belongs to, the `{eventId}` of its `/event/{eventId}/…` URL. */
internal fun seriesOf(event: ScrapedEvent): String = event.sourceUrl.substringAfter("/event/").substringBefore('/')

val FREILAND_LIMITATIONS =
    VenueLimitations(
        EventSource.FREILAND,
        AcceptedLimitation(LimitedAspect.ARTISTS, "the lineup is prose that every date of a series repeats", verified = "2026-12-13"),
        AcceptedLimitation(LimitedAspect.GENRE, "the categories name formats, not styles", verified = "2026-12-13"),
        AcceptedLimitation(LimitedAspect.PRICE, "the site prints no price; tickets are sold at the door or in a shop", verified = "2026-12-13"),
        AcceptedLimitation(LimitedAspect.PROMOTERS, "the organiser line names a series and its collective in one phrase", verified = "2026-12-13"),
        AcceptedLimitation(LimitedAspect.SOLD_OUT, "the site carries no sold-out badge", verified = "2026-12-13"),
        AcceptedLimitation(LimitedAspect.CANCELLATION, "the site drops a cancelled date instead of marking it", verified = "2026-12-13"),
        AcceptedLimitation(
            LimitedAspect.TICKET_URL,
            "most nights name no shop or are free, and the presale nights point at the house's general tickets page in plain text",
            verified = "2026-12-29"
        )
    )
