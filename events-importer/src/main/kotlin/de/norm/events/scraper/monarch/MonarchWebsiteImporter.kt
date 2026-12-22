package de.norm.events.scraper.monarch

import de.norm.events.scraper.AbstractSinglePageWebsiteImporter
import de.norm.events.scraper.AcceptedLimitation
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.LimitedAspect
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.ScrapedField
import de.norm.events.scraper.VenueLimitations
import de.norm.events.scraper.isDitixEventPage
import de.norm.events.scraper.readDitixEventPage
import de.norm.events.scraper.withDitixPage
import org.jsoup.nodes.Document
import org.springframework.stereotype.Component

/**
 * Website importer for Monarch Berlin's retro `programm.php` event listing.
 *
 * The whole programme is one hand-coded PHP page with no detail pages: [HtmlFetcher] fetches it
 * conditionally (ETag / Last-Modified), [MonarchOverviewPageScraper] parses it. A night whose
 * ticket link is a ditix event page gets that page read ([readDitixEventPage]) for its text, end
 * and prices. Every other night is not fetched.
 *
 * @see MonarchOverviewPageScraper for the HTML parsing logic.
 * @see <a href="https://kottimonarch.de/programm.php">Monarch programme</a>
 */
@Component
class MonarchWebsiteImporter(
    htmlFetcher: HtmlFetcher
) : AbstractSinglePageWebsiteImporter(htmlFetcher, "Monarch", MonarchOverviewPageScraper()::scrape) {
    override val eventSource: EventSource = EventSource.MONARCH
    override val listsWholeProgramme: Boolean = true

    override val enrichFromEventPage: (ScrapedEvent, Document) -> ScrapedEvent? = { listed, document ->
        readDitixEventPage(document)?.let(listed::withDitixPage)
    }

    override fun hasEventPage(event: ScrapedEvent): Boolean = isDitixEventPage(event.sourceUrl)

    override val eventPageOwns: Set<ScrapedField> = setOf(ScrapedField.DESCRIPTION, ScrapedField.GENRE, ScrapedField.PRICES, ScrapedField.RUN_DATES)
}

val MONARCH_LIMITATIONS =
    VenueLimitations(
        EventSource.MONARCH,
        AcceptedLimitation(
            LimitedAspect.PER_EVENT_PAGE,
            "the site is hand-coded PHP with no per-event URLs; a night with a ditix ticket page points at that page",
            verified = "2026-12-22"
        ),
        AcceptedLimitation(LimitedAspect.START_TIME, "some nights print a date with no clock, `Samstag 24/10/2026-`", verified = "2026-10-17"),
        AcceptedLimitation(
            LimitedAspect.PRICE,
            "the page prints a Ticket Vorverkauf link, never an amount; only a night whose link is a ditix page has a price",
            verified = "2026-12-22"
        ),
        AcceptedLimitation(
            LimitedAspect.GENRE,
            "the page lists only date, title and ticket link; a \"(KONZERT)\" marker is its only classification",
            verified = "2026-09-30"
        ),
        AcceptedLimitation(LimitedAspect.IMAGE, "the venue prints no image per night, only one monthly programme poster", verified = "2026-10-13"),
        AcceptedLimitation(LimitedAspect.PROMOTERS, "a presenter is named only on a rare night", verified = "2026-10-27"),
        AcceptedLimitation(
            LimitedAspect.DESCRIPTION,
            "a blurb shares the `td.tom` cell with support acts and door notes, with no separator, so only a night with a ditix ticket page has text",
            verified = "2026-12-22"
        )
    )
