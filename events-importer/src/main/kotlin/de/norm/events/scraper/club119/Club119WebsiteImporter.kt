package de.norm.events.scraper.club119

import de.norm.events.scraper.AbstractSinglePageWebsiteImporter
import de.norm.events.scraper.AcceptedLimitation
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.LimitedAspect
import de.norm.events.scraper.VenueLimitations
import org.springframework.stereotype.Component

/**
 * Website importer for [119]: the homepage alone, which carries the whole programme in a script.
 *
 * @see Club119HomePageScraper for the rows.
 * @see <a href="https://119berlin.de/#programm">[119] programme</a>
 */
@Component
class Club119WebsiteImporter(
    htmlFetcher: HtmlFetcher
) : AbstractSinglePageWebsiteImporter(htmlFetcher, "[119]", Club119HomePageScraper()::scrape) {
    override val eventSource: EventSource = EventSource.CLUB_119
    override val listsWholeProgramme: Boolean = true
}

val CLUB_119_LIMITATIONS =
    VenueLimitations(
        EventSource.CLUB_119,
        AcceptedLimitation(LimitedAspect.DESCRIPTION, "the programme names a title and a line-up per night, no text about it", verified = "2026-12-27"),
        AcceptedLimitation(LimitedAspect.EVENT_TYPE, "the programme has no category", verified = "2026-12-27"),
        AcceptedLimitation(LimitedAspect.GENRE, "the programme has no genre; every night takes the club's Techno default", verified = "2026-12-27"),
        AcceptedLimitation(LimitedAspect.IMAGE, "the programme shows no flyer", verified = "2026-12-27"),
        AcceptedLimitation(
            LimitedAspect.PER_EVENT_PAGE,
            "the programme is one anchor on the homepage; each night links only to Resident Advisor",
            verified = "2026-12-27"
        ),
        AcceptedLimitation(LimitedAspect.DOORS_TIME, "the programme has a start and an end per night and no doors time", verified = "2026-12-27"),
        AcceptedLimitation(LimitedAspect.PRICE, "most nights print no price; tickets are sold on Resident Advisor", verified = "2026-12-27"),
        AcceptedLimitation(LimitedAspect.PROMOTERS, "the programme does not name the outside crews that host some nights", verified = "2026-12-27"),
        AcceptedLimitation(LimitedAspect.ARTISTS, "a night names no act until its line-up is announced", verified = "2026-12-27"),
        houseGenre = "Techno"
    )
