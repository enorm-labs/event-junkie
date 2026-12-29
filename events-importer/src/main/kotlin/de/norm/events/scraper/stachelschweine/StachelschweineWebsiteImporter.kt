package de.norm.events.scraper.stachelschweine

import de.norm.events.event.EventType
import de.norm.events.event.SpokenLanguage
import de.norm.events.scraper.AbstractSinglePageWebsiteImporter
import de.norm.events.scraper.AcceptedLimitation
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.LimitedAspect
import de.norm.events.scraper.SharedPages
import de.norm.events.scraper.VenueLimitations
import org.springframework.stereotype.Component

/**
 * Website importer for Die Stachelschweine in the Europa-Center. `/spielplan` lists every scheduled
 * performance, about five months, on one page. Each programme page is then read once, for its text,
 * photo and cast, and applied to every performance that links it, through [sharedPages]. A performance
 * whose page fails is flagged, so the upsert keeps what it stored.
 *
 * The ensemble's plays and the soloists' programmes are Kabarett, `COMEDY`. A live podcast, named in
 * the listing's title or the page's heading, is a `READING` (EVENT_SCOPE.md §2).
 *
 * @see StachelschweineSpielplanScraper for the listing.
 * @see <a href="https://diestachelschweine.de/spielplan">Die Stachelschweine Spielplan</a>
 */
@Component
class StachelschweineWebsiteImporter(
    htmlFetcher: HtmlFetcher
) : AbstractSinglePageWebsiteImporter(htmlFetcher, "Die Stachelschweine", StachelschweineSpielplanScraper()::scrape) {
    override val eventSource: EventSource = EventSource.STACHELSCHWEINE

    override val sharedPages: SharedPages<StachelschweineProgramme> =
        SharedPages(StachelschweineProgrammPageScraper()::scrape, { programme, event ->
            event.copy(
                description = programme.description,
                imageUrl = programme.imageUrl,
                eventType = if (programme.podcast) EventType.READING.name else event.eventType,
                artists = (event.artists + programme.cast).distinctBy { it.name.lowercase() }
            )
        })
}

/** German is the house language: the ensemble, its soloists and its guests all play in German. */
val STACHELSCHWEINE_LIMITATIONS =
    VenueLimitations(
        EventSource.STACHELSCHWEINE,
        AcceptedLimitation(LimitedAspect.DOORS_TIME, "the spielplan states one time per performance", verified = "2026-12-29"),
        AcceptedLimitation(LimitedAspect.PRICE_BOX_OFFICE, "the spielplan states only the cheapest presale category", verified = "2026-12-29"),
        AcceptedLimitation(LimitedAspect.ARTISTS, "a guest show's page can name its performer only in its heading", verified = "2026-12-29"),
        AcceptedLimitation(LimitedAspect.SOLD_OUT, "the spielplan shows no ticket status, only the ticket shop does", verified = "2026-12-29"),
        AcceptedLimitation(LimitedAspect.GENRE, "the house names no genre", verified = "2026-12-29"),
        AcceptedLimitation(LimitedAspect.PROMOTERS, "a guest show is tagged as one but names no presenter", verified = "2026-12-29"),
        AcceptedLimitation(LimitedAspect.PER_EVENT_PAGE, "the site has one page per programme, shared by all its performances", verified = "2026-12-29"),
        houseLanguage = SpokenLanguage.GERMAN
    )
