package de.norm.events.scraper.houseofmusic

import de.norm.events.scraper.AbstractSinglePageWebsiteImporter
import de.norm.events.scraper.AcceptedLimitation
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.LimitedAspect
import de.norm.events.scraper.VenueLimitations
import org.springframework.stereotype.Component

/**
 * Website importer for House of Music: the home page alone, whose Wix Events widget holds every event.
 *
 * @see HouseOfMusicOverviewPageScraper for the warmup payload.
 */
@Component
class HouseOfMusicWebsiteImporter(
    htmlFetcher: HtmlFetcher
) : AbstractSinglePageWebsiteImporter(htmlFetcher, "House of Music", HouseOfMusicOverviewPageScraper()::scrape) {
    override val eventSource: EventSource = EventSource.HOUSE_OF_MUSIC
    override val listsWholeProgramme: Boolean = true
}

val HOUSE_OF_MUSIC_LIMITATIONS =
    VenueLimitations(
        EventSource.HOUSE_OF_MUSIC,
        AcceptedLimitation(LimitedAspect.DOORS_TIME, "the programme names one time per event", verified = "2026-10-08"),
        AcceptedLimitation(LimitedAspect.END_TIME, "the venue hides the end on most events", verified = "2026-10-08"),
        AcceptedLimitation(
            LimitedAspect.PRICE,
            "every event but the quiz sells its tickets elsewhere, and the payload carries no price; the quiz's text names its door price",
            verified = "2026-12-09"
        ),
        AcceptedLimitation(LimitedAspect.IMAGE, "the widget shows no images, and the events carry none", verified = "2026-10-08"),
        AcceptedLimitation(LimitedAspect.DESCRIPTION, "only the quizzes carry a text", verified = "2026-12-09"),
        AcceptedLimitation(LimitedAspect.GENRE, "the payload carries no category, and the titles name no style", verified = "2026-10-08"),
        AcceptedLimitation(LimitedAspect.PER_EVENT_PAGE, "the venue hides each event's own page", verified = "2026-10-13"),
        AcceptedLimitation(LimitedAspect.PROMOTERS, "the venue presents every night itself", verified = "2026-10-13"),
        AcceptedLimitation(
            LimitedAspect.ARTISTS,
            "the payload carries no line-up; a quiz bills no act, and a concert is named only by its title",
            verified = "2026-12-10"
        ),
        AcceptedLimitation(
            LimitedAspect.TICKET_URL,
            "a quiz takes a free team sign-up on the venue's own site and sells no ticket; entry is paid on the night",
            verified = "2026-12-10"
        )
    )
