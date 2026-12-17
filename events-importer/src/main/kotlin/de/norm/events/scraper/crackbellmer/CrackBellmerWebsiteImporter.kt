package de.norm.events.scraper.crackbellmer

import de.norm.events.common.BERLIN
import de.norm.events.scraper.AbstractSinglePageWebsiteImporter
import de.norm.events.scraper.AcceptedLimitation
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.LimitedAspect
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.VenueLimitations
import org.jsoup.nodes.Document
import org.springframework.stereotype.Component
import java.time.Clock

/**
 * Website importer for Crack Bellmer, the RAW-Gelände microclub and dance bar, on Webflow.
 *
 * Listing → event page, but not the merge [de.norm.events.scraper.AbstractTwoPageWebsiteImporter]
 * performs:
 * 1. [HtmlFetcher] fetches `/program/this-month` conditionally (ETag / Last-Modified). All three
 * month tabs serve the same markup — the whole programme in one Finsweet CMS list, filtered
 * client-side — so one fetch gets everything.
 * 2. [CrackBellmerOverviewPageScraper] parses every `.event-item`, supplying every stored field
 * and dropping the passed nights the listing carries.
 * 3. Each remaining event's `/events/<slug>` page adds its blurb, the doors line in it and its ticket-shop link
 * ([CrackBellmerDetailPageScraper]).
 *
 * Step 3 runs in [enrichFromEventPage] rather than through that merge: the event page adds only
 * the blurb and what it says about the doors, and spells its date without a year, so it is not the primary
 * source the two-page base's detail scraper must be. A failed or blurb-less event page is not fatal —
 * the night keeps its listing data, flagged `detailUnavailable` so the upsert keeps the stored
 * blurb (see #2425).
 *
 * @see CrackBellmerOverviewPageScraper for the listing parsing logic.
 * @see CrackBellmerDetailPageScraper for the event-page blurb.
 * @see <a href="https://www.crackbellmer.de/program/this-month">Crack Bellmer programme</a>
 */
@Component
class CrackBellmerWebsiteImporter(
    htmlFetcher: HtmlFetcher,
    /** Clock for the listing scraper's past-event cutoff; override in tests. */
    clock: Clock = Clock.system(BERLIN)
) : AbstractSinglePageWebsiteImporter(htmlFetcher, "the Crack Bellmer listing", CrackBellmerOverviewPageScraper(clock)::scrape) {
    override val eventSource: EventSource = EventSource.CRACK_BELLMER
    override val listsWholeProgramme: Boolean = true

    private val detailPageScraper = CrackBellmerDetailPageScraper()

    override val enrichFromEventPage: (ScrapedEvent, Document) -> ScrapedEvent? = ::addEventPageFields

    /**
     * The blurb, the doors time and free-entry note of its doors line (#4930), and its ticket-shop link (#6792).
     * A doors line without a note leaves the note to the blurb's first free-entry sentence (#6248).
     */
    private fun addEventPageFields(
        event: ScrapedEvent,
        document: Document
    ): ScrapedEvent? {
        val description = detailPageScraper.scrapeDescription(document) ?: return null
        val doors = detailPageScraper.scrapeDoors(document)
        return event.copy(
            description = description,
            doorsTime = doors?.time ?: event.doorsTime,
            ticketUrl = detailPageScraper.scrapeTicketUrl(document) ?: event.ticketUrl,
            priceNote = doors?.freeEntryNote ?: detailPageScraper.scrapeFreeEntryNote(document) ?: event.priceNote
        )
    }
}

val CRACK_BELLMER_LIMITATIONS =
    VenueLimitations(
        EventSource.CRACK_BELLMER,
        AcceptedLimitation(
            LimitedAspect.EVENT_TYPE,
            "the venue emits no category at all; the type is read from the title and then the genre line",
            verified = "2026-12-17"
        ),
        AcceptedLimitation(
            LimitedAspect.PRICE,
            "most nights print no entry price; a free-entry line in the blurb is kept as the note",
            verified = "2026-12-10"
        ),
        AcceptedLimitation(LimitedAspect.DESCRIPTION, "most event pages are a genre line and an act line, with no text", verified = "2026-12-07"),
        AcceptedLimitation(
            LimitedAspect.TICKET_URL,
            "most nights link no ticket shop; an Eventbrite link in the blurb is read",
            verified = "2026-12-17"
        ),
        AcceptedLimitation(LimitedAspect.IMAGE, "a night without a CMS poster renders the Webflow placeholder, so it has no image", verified = "2026-11-16"),
        AcceptedLimitation(LimitedAspect.PROMOTERS, "the venue presents every night itself", verified = "2026-10-13")
    )
