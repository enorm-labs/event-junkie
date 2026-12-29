package de.norm.events.scraper.incognito

import de.norm.events.scraper.AbstractSinglePageWebsiteImporter
import de.norm.events.scraper.AcceptedLimitation
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.LimitedAspect
import de.norm.events.scraper.VenueLimitations
import org.springframework.stereotype.Component

/**
 * Website importer for the Incognito Showpalast: the WordPress programme view `?incognito_ansicht=programm`, whose
 * markup embeds every upcoming date as JSON. The older Elementor `/events/` page carries no events.
 *
 * @see IncognitoProgrammePageScraper for the rows.
 * @see <a href="https://incognito-berlin.com/?incognito_ansicht=programm">Incognito programme</a>
 */
@Component
class IncognitoWebsiteImporter(
    htmlFetcher: HtmlFetcher
) : AbstractSinglePageWebsiteImporter(htmlFetcher, "Incognito", IncognitoProgrammePageScraper()::scrape) {
    override val eventSource: EventSource = EventSource.INCOGNITO
    override val listsWholeProgramme: Boolean = true
}

val INCOGNITO_LIMITATIONS =
    VenueLimitations(
        EventSource.INCOGNITO,
        AcceptedLimitation(LimitedAspect.DOORS_TIME, "the programme data gives a doors time for a few shows only", verified = "2026-12-26"),
        AcceptedLimitation(LimitedAspect.END_TIME, "the programme data has no end time", verified = "2026-12-26"),
        AcceptedLimitation(LimitedAspect.GENRE, "the programme data has no genre", verified = "2026-12-26"),
        AcceptedLimitation(
            LimitedAspect.PRICE,
            "the programme data has no ticket price; shows sell on Weeztix, Eventim or Eventbrite, and karaoke states a minimum spend",
            verified = "2026-12-26"
        ),
        AcceptedLimitation(
            LimitedAspect.ARTISTS,
            "the programme data names the performers in its prose, and its artist field is mostly empty",
            verified = "2026-12-26"
        ),
        AcceptedLimitation(LimitedAspect.PROMOTERS, "the programme data names no promoter", verified = "2026-12-26"),
        AcceptedLimitation(
            LimitedAspect.TICKET_URL,
            "the karaoke nights are free and link no shop, and a few specials and shows link none either",
            verified = "2026-12-29"
        )
    )
