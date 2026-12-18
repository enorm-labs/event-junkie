package de.norm.events.scraper.capitolkw

import de.norm.events.scraper.AbstractSinglePageWebsiteImporter
import de.norm.events.scraper.AcceptedLimitation
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.LimitedAspect
import de.norm.events.scraper.VenueLimitations
import org.springframework.stereotype.Component

/**
 * Website importer for the CAPITOL Königs Wusterhausen, a cinema whose Kulturbühne series (`/reihe/S2`) holds its stage shows.
 *
 * Only that series is read: the rest of the programme is film. The series page embeds every show as JSON, and an event's
 * own page adds nothing to it, so one fetch is the whole import.
 *
 * @see CapitolKwSeriesPageScraper for the parsing.
 * @see <a href="https://www.capitol-kw.de/reihe/S2/Kulturb%26uuml%3Bhne">CAPITOL Kulturbühne</a>
 */
@Component
class CapitolKwWebsiteImporter(
    htmlFetcher: HtmlFetcher
) : AbstractSinglePageWebsiteImporter(htmlFetcher, "CAPITOL Königs Wusterhausen", CapitolKwSeriesPageScraper()::scrape) {
    override val eventSource: EventSource = EventSource.CAPITOL_KOENIGS_WUSTERHAUSEN
    override val listsWholeProgramme: Boolean = true
}

val CAPITOL_KOENIGS_WUSTERHAUSEN_LIMITATIONS =
    VenueLimitations(
        EventSource.CAPITOL_KOENIGS_WUSTERHAUSEN,
        AcceptedLimitation(LimitedAspect.PRICE, "the series prints no price; tickets are sold at the cinema's counter", verified = "2026-12-17"),
        AcceptedLimitation(LimitedAspect.TICKET_URL, "the cinema sells Kulturbühne tickets only at its own counter, not online", verified = "2026-12-17"),
        AcceptedLimitation(LimitedAspect.DOORS_TIME, "each show states one start time", verified = "2026-12-17"),
        AcceptedLimitation(LimitedAspect.END_TIME, "the series prints no closing time", verified = "2026-12-17"),
        AcceptedLimitation(
            LimitedAspect.ARTISTS,
            "the series names an act only before the title's colon, and a production title such as a guest review names none",
            verified = "2026-12-18"
        ),
        AcceptedLimitation(LimitedAspect.GENRE, "the series names a stage format, never a musical style", verified = "2026-12-17"),
        AcceptedLimitation(LimitedAspect.PROMOTERS, "the cinema presents the series itself, and a show names no organiser", verified = "2026-12-18")
    )
