package de.norm.events.scraper.morphine

import de.norm.events.scraper.AbstractTwoPageWebsiteImporter
import de.norm.events.scraper.AcceptedLimitation
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.LimitedAspect
import de.norm.events.scraper.ScrapedField
import de.norm.events.scraper.VenueLimitations
import org.springframework.stereotype.Component

/**
 * Website importer for Morphine Raum, the Kreuzberg concert room of the Morphine Records label.
 *
 * Hand-coded on Kirby, fully server-rendered — no JSON-LD, no REST or GraphQL, no third-party
 * calendar widget — so two HTML pages:
 * 1. [HtmlFetcher] fetches `/events` conditionally. The venue sits behind Varnish and returns
 * neither `ETag` nor `Last-Modified`, so the conditional request is a no-op and every run
 * re-reads the page; one request, and correct if the headers ever appear.
 * 2. [MorphineOverviewPageScraper] parses the rows — discovery list, plus the date and title
 * that stand in when a detail fetch fails.
 * 3. Each `/events/<slug>` page via [MorphineDetailPageScraper] — door and start times, lineup,
 * description, image and pricing.
 *
 * The whole programme is on that one listing — around a dozen nights running two months out —
 * so nothing to paginate and no month pages to walk.
 *
 * @see MorphineOverviewPageScraper for overview parsing (discovery, date, fallback).
 * @see MorphineDetailPageScraper for detail parsing (times, lineup, description, image, prices).
 * @see <a href="http://www.morphinerecords.com/events">Morphine Raum event listing</a>
 */
@Component
class MorphineWebsiteImporter(
    htmlFetcher: HtmlFetcher
) : AbstractTwoPageWebsiteImporter(htmlFetcher, MorphineOverviewPageScraper()::scrape, MorphineDetailPageScraper()::scrape) {
    override val eventSource: EventSource = EventSource.MORPHINE
    override val listsWholeProgramme: Boolean = true
    override val detailPageOwns: Set<ScrapedField> = setOf(ScrapedField.IMAGE, ScrapedField.ARTISTS)
}

val MORPHINE_LIMITATIONS =
    VenueLimitations(
        EventSource.MORPHINE,
        AcceptedLimitation(LimitedAspect.GENRE, "the venue publishes no genre", verified = "2026-08-25"),
        AcceptedLimitation(LimitedAspect.SOLD_OUT, "the venue flags nothing sold out", verified = "2026-08-25"),
        AcceptedLimitation(LimitedAspect.CANCELLATION, "a dropped night is removed from the listing rather than flagged", verified = "2026-08-25"),
        AcceptedLimitation(
            LimitedAspect.TICKET_URL,
            "most nights publish no ticket link, and the advance-sale button posts to PayPal rather than linking anywhere",
            verified = "2026-11-06"
        ),
        AcceptedLimitation(
            LimitedAspect.PRICE,
            "nearly every night is priced as a sliding scale or donation range, which the model has no field for, so the wording is kept verbatim as the note",
            verified = "2026-08-25"
        ),
        AcceptedLimitation(
            LimitedAspect.IMAGE,
            "the venue uploads print-size PNG posters; one over 8 MiB is refused by the image fetch",
            verified = "2026-12-09"
        )
    )
