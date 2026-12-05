package de.norm.events.scraper.colosseum

import de.norm.events.event.EventType
import de.norm.events.scraper.AbstractTwoPageWebsiteImporter
import de.norm.events.scraper.AcceptedLimitation
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.LimitedAspect
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.ScrapedField
import de.norm.events.scraper.VenueLimitations
import org.springframework.stereotype.Component

/**
 * Website importer for Colosseum's Wix Events programme.
 *
 * The whole programme — prices, sold-out flags and external ticket shops included — is in the
 * `wix-warmup-data` payload of the single `/event` page, so one HTTP request per cycle:
 * [HtmlFetcher] fetches `/event` conditionally (Wix serves a weak `ETag`),
 * [ColosseumOverviewPageScraper] parses the embedded JSON.
 *
 * **The `/details-registrierung/<slug>` pages are fetched for their times, their price and their text** (#1684, #4686). The
 * listing carries one `startDate` per event, and that time is the doors more often than the start
 * — 10 of 18 live events against 8 — so a row built from the listing alone puts a door time in
 * `startTime` more often than not. [ColosseumDetailPageScraper] reads the event's own `Einlass`
 * and `Beginn` lines, its ticket price (#1954) and its own text as the description; the listing's
 * record is kept for everything else. One field stays refused:
 * - Their `about` is *not* per-event text. Each event is created by cloning an old one and that
 * section is never rewritten, so the same 3,440-character block — a Dustin O'Halloran biography
 * opening "Einlass: 19 Uhr / Beginn: 20 Uhr" — is served for a Cornelia Funke reading, an Irvine
 * Welsh evening and a football talk alike. It would attach a stranger's biography to nearly every
 * event, and it is the second Einlass line the time parsing steps over.
 *
 * The widget ships the upcoming window only (18 events) and reports `hasMore: true`; the rest
 * needs the authenticated widget API, as at MAXXIM. First page only is the standing decision
 * (ADR-007 §"Pagination — First Page Only"), and the events beyond it are the far-future tail —
 * the window already runs about six weeks out.
 *
 * @see ColosseumOverviewPageScraper for the parsing logic.
 * @see <a href="https://www.colosseumberlin.com/event">Colosseum programme</a>
 */
@Component
class ColosseumWebsiteImporter(
    htmlFetcher: HtmlFetcher
) : AbstractTwoPageWebsiteImporter(htmlFetcher, ColosseumOverviewPageScraper()::scrape, ColosseumDetailPageScraper()::scrape) {
    override val eventSource: EventSource = EventSource.COLOSSEUM

    /** The listing's time is often the doors and its price the checkout total with fees (#2505). */
    override val detailPageOwns: Set<ScrapedField> = setOf(ScrapedField.START_TIME, ScrapedField.PRICES)

    /**
     * Keeps the listing's record whole and takes the two times from the event's own page.
     *
     * The listing is the richer source — prices, the sold-out flag, the poster, the ticket shop and
     * the type are all read from it. A page that states no clock leaves the listing's time where it
     * was. The page's own text types only a night the listing left `OTHER` (#2992).
     */
    override fun fillGapsFromOverview(
        primary: ScrapedEvent,
        fallback: ScrapedEvent
    ): ScrapedEvent =
        fallback.withGapsFrom(primary).copy(
            eventType = primary.eventType?.takeIf { fallback.eventType == EventType.OTHER.name } ?: fallback.eventType,
            doorsTime = primary.doorsTime ?: fallback.doorsTime,
            startTime = primary.startTime ?: fallback.startTime,
            // The ticket's own price wins over the listing's checkout total; the note follows it.
            pricePresale = primary.pricePresale ?: fallback.pricePresale,
            priceNote = if (primary.pricePresale != null) primary.priceNote else fallback.priceNote
        )
}

val COLOSSEUM_LIMITATIONS =
    VenueLimitations(
        EventSource.COLOSSEUM,
        AcceptedLimitation(
            LimitedAspect.EVENT_TYPE,
            "`categories` is empty on every event, so the type is inferred from the title, the subtitle and the event's own text",
            verified = "2026-10-14"
        ),
        AcceptedLimitation(
            LimitedAspect.DOORS_TIME,
            "an event whose own page states no Einlass line keeps the listing's single time as the start, and gets no doors",
            verified = "2026-09-22"
        ),
        AcceptedLimitation(LimitedAspect.GENRE, "the house names no genre field; styles appear only in the prose", verified = "2026-12-05"),
        AcceptedLimitation(
            LimitedAspect.ARTISTS,
            "a title is as often an event name as a performer's, so only a special guest, a talk's guest and host, a LIVE MUSIK list " +
                "or a subtitle that opens with the title bills acts",
            verified = "2026-11-30"
        ),
        AcceptedLimitation(LimitedAspect.PRICE, "an event sold through Eventim, Dice or its promoter prints no figure", verified = "2026-10-13"),
        AcceptedLimitation(LimitedAspect.PROMOTERS, "the venue presents every night itself", verified = "2026-10-13")
    )
