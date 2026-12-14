package de.norm.events.scraper.parkdeck

import de.norm.events.scraper.AbstractJsonApiImporter
import de.norm.events.scraper.AcceptedLimitation
import de.norm.events.scraper.ApiClient
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.LimitedAspect
import de.norm.events.scraper.VenueLimitations
import org.springframework.stereotype.Component

/**
 * Website importer for the Parkdeck Eventlocation in Potsdam-Babelsberg, an Astro site.
 *
 * The homepage and `/events/` render their lists in the browser from one JSON feed, `/api/events/`, which carries the
 * whole programme, a few months ahead, with past nights the page hides itself. The configured URL is that feed, read
 * verbatim ([ParkdeckApiScraper]). It sends no validators, so every run is a full import.
 *
 * @see <a href="https://www.parkdeck-potsdam.de/events/">Parkdeck Veranstaltungen</a>
 */
@Component
class ParkdeckWebsiteImporter(
    apiClient: ApiClient
) : AbstractJsonApiImporter(apiClient, "Parkdeck", { json, _ -> ParkdeckApiScraper().scrape(json) }) {
    override val eventSource: EventSource = EventSource.PARKDECK
    override val listsWholeProgramme: Boolean = true
}

val PARKDECK_LIMITATIONS =
    VenueLimitations(
        EventSource.PARKDECK,
        AcceptedLimitation(LimitedAspect.PER_EVENT_PAGE, "the feed has no id and no page per event", verified = "2026-12-13"),
        AcceptedLimitation(LimitedAspect.IMAGE, "the feed's banner field is empty on every night", verified = "2026-12-13"),
        AcceptedLimitation(
            LimitedAspect.PRICE,
            "the feed's price field is empty on every night; prices are only in the ticket shop",
            verified = "2026-12-13"
        ),
        AcceptedLimitation(LimitedAspect.DOORS_TIME, "the feed gives one time per night", verified = "2026-12-13"),
        AcceptedLimitation(LimitedAspect.END_TIME, "the feed gives no end; a night states one only in its text", verified = "2026-12-13"),
        AcceptedLimitation(
            LimitedAspect.GENRE,
            "the feed has no genre field; a night's style is read from its title and text, or none",
            verified = "2026-12-13"
        ),
        AcceptedLimitation(LimitedAspect.TICKET_URL, "a night with entry at the door links no ticket shop", verified = "2026-12-13"),
        AcceptedLimitation(
            LimitedAspect.ARTISTS,
            "a DJ is named only in a subtitle's `mit DJ …` tail; a night that names its DJs only in the text, or none, bills no one",
            verified = "2026-12-13"
        ),
        AcceptedLimitation(
            LimitedAspect.PROMOTERS,
            "the feed has no organiser field, and the house runs its own series (`unsere Reihe`)",
            verified = "2026-12-14"
        )
    )
