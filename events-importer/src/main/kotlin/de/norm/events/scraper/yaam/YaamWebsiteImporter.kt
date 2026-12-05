package de.norm.events.scraper.yaam

import de.norm.events.event.EventType
import de.norm.events.scraper.AbstractTecImporter
import de.norm.events.scraper.AcceptedLimitation
import de.norm.events.scraper.ApiClient
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.LimitedAspect
import de.norm.events.scraper.VenueLimitations
import org.springframework.stereotype.Component

/**
 * Website importer for YAAM, the socio-cultural centre at Schillingbrücke, over the venue's **The Events Calendar**
 * REST API. The `/programm/` page is a Divi calendar widget over the same plugin.
 *
 * @see YaamApiScraper for the field mapping.
 * @see <a href="https://yaam.de/programm/">YAAM programme</a>
 */
@Component
class YaamWebsiteImporter(
    apiClient: ApiClient
) : AbstractTecImporter(apiClient, "YAAM", YaamApiScraper()::scrapePage, MAX_PAGES) {
    override val eventSource: EventSource = EventSource.YAAM

    private companion object {
        /** Safety bound on the cursor walk; the programme is one page today. */
        const val MAX_PAGES = 10
    }
}

val YAAM_LIMITATIONS =
    VenueLimitations(
        EventSource.YAAM,
        AcceptedLimitation(LimitedAspect.DOORS_TIME, "an event carries one start time only", verified = "2026-10-15"),
        AcceptedLimitation(LimitedAspect.GENRE, "no event sets a category; the style is only in the prose", verified = "2026-10-15"),
        AcceptedLimitation(
            LimitedAspect.PRICE,
            "`cost` is empty on every event; an amount appears only in the description prose",
            verified = "2026-12-05"
        ),
        AcceptedLimitation(LimitedAspect.TICKET_URL, "`website` is empty on every event", verified = "2026-10-15"),
        AcceptedLimitation(
            LimitedAspect.ARTISTS,
            "the API has no line-up field, so every event names its acts only in free prose or on the flyer, and a jam session " +
                "names only its host series",
            verified = "2026-12-04"
        ),
        AcceptedLimitation(LimitedAspect.PROMOTERS, "every event names the venue itself as organizer", verified = "2026-10-15"),
        houseGenre = "Reggae, Dancehall",
        // A YAAM concert plays funk, jazz or soul as often as reggae, so only a club night takes it.
        houseGenreTypes = setOf(EventType.PARTY)
    )
