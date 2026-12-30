package de.norm.events.scraper.bflat

import de.norm.events.common.BERLIN
import de.norm.events.scraper.AbstractSinglePageWebsiteImporter
import de.norm.events.scraper.AcceptedLimitation
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.LimitedAspect
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.ScrapedField
import de.norm.events.scraper.VenueLimitations
import org.jsoup.nodes.Document
import org.springframework.stereotype.Component
import java.time.Clock

/**
 * Website importer for B-Flat's Squarespace events page.
 *
 * `/events` lists every upcoming concert ([BFlatOverviewPageScraper]). Each event's own page adds the style, the doors
 * time, the blurb in German and English and the price ([BFlatEventPageScraper]). The collection's `?format=json` is
 * disallowed by `robots.txt`, so the HTML is the source.
 *
 * @see <a href="https://b-flat-berlin.de/events">B-Flat programme</a>
 */
@Component
class BFlatWebsiteImporter(
    htmlFetcher: HtmlFetcher,
    clock: Clock = Clock.system(BERLIN)
) : AbstractSinglePageWebsiteImporter(htmlFetcher, "B-Flat", BFlatOverviewPageScraper(clock)::scrape) {
    override val eventSource: EventSource = EventSource.B_FLAT
    override val listsWholeProgramme: Boolean = true
    override val enrichFromEventPage: (ScrapedEvent, Document) -> ScrapedEvent? = BFlatEventPageScraper()::enrich
    override val eventPageOwns: Set<ScrapedField> = setOf(ScrapedField.DESCRIPTION, ScrapedField.PRICES, ScrapedField.GENRE)
}

val B_FLAT_LIMITATIONS =
    VenueLimitations(
        EventSource.B_FLAT,
        AcceptedLimitation(LimitedAspect.PRICE_PRESALE, "the venue prints one price and a reduced one, with no presale", verified = "2026-12-30"),
        AcceptedLimitation(LimitedAspect.TICKET_URL, "the venue takes reservations by phone and e-mail and sells no tickets online", verified = "2026-12-30"),
        AcceptedLimitation(LimitedAspect.PROMOTERS, "the venue presents every night itself", verified = "2026-12-30")
    )
