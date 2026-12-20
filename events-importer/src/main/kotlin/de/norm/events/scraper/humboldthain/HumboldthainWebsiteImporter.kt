package de.norm.events.scraper.humboldthain

import de.norm.events.common.BERLIN
import de.norm.events.event.EventType
import de.norm.events.scraper.AbstractJsonApiImporter
import de.norm.events.scraper.AcceptedLimitation
import de.norm.events.scraper.ApiClient
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.LimitedAspect
import de.norm.events.scraper.VenueLimitations
import org.springframework.stereotype.Component
import java.time.Clock

/**
 * Website importer for Humboldthain Club Berlin.
 *
 * The WordPress site (`humbikult.com`, which the club's old domain wraps in an iframe) publishes
 * its programme only through an embedded Elfsight "Event Calendar" widget rendering client-side —
 * the served HTML has no events. The
 * widget's public boot API returns the whole calendar as clean JSON: the most stable source
 * (ADR-007 §"Selector Strategy" — structured data is priority 1), no headless browser needed.
 * 1. [ApiClient.fetchJson] fetches the boot JSON (shared politeness throttle and User-Agent).
 * The configured `url` is the boot endpoint with the widget id
 * (`core.service.elfsight.com/p/boot/?w=<widgetId>`), used verbatim — all events come back in
 * one response (ADR-007 first-page-only).
 * 2. [HumboldthainApiScraper] parses it into [de.norm.events.scraper.ScrapedEvent]s, expanding
 * the weekly resident night into one event per occurrence.
 *
 * Conditional requests are deliberately unused. The boot API sends an ETag, but honouring it
 * would freeze the recurrence horizon: the resident night's occurrences derive from "today", so
 * a 304 on an unchanged calendar would stop that window advancing (the reason
 * [de.norm.events.scraper.havanna.HavannaWebsiteImporter] re-fetches every run). `etag` /
 * `lastModified` are ignored and every import returns [ImportResult.Success][de.norm.events.scraper.ImportResult.Success] with `null` cache
 * headers — never [ImportResult.NotModified][de.norm.events.scraper.ImportResult.NotModified]. Re-imports stay cheap and safe because
 * persistence upserts idempotently by `sourceId`.
 *
 * @see HumboldthainApiScraper for the JSON parsing and recurrence expansion.
 * @see <a href="https://www.humbikult.com/">Humboldthain Club</a>
 */
@Component
class HumboldthainWebsiteImporter(
    apiClient: ApiClient,
    /** Clock anchoring the rolling recurrence horizon; override in tests. */
    clock: Clock = Clock.system(BERLIN)
) : AbstractJsonApiImporter(apiClient, "Humboldthain Club", { json, _ -> HumboldthainApiScraper(clock).scrape(json) }) {
    override val eventSource: EventSource = EventSource.HUMBOLDTHAIN
}

val HUMBOLDTHAIN_LIMITATIONS =
    VenueLimitations(
        EventSource.HUMBOLDTHAIN,
        AcceptedLimitation(LimitedAspect.PER_EVENT_PAGE, "the calendar widget exposes no per-event URLs", verified = "2026-08-25"),
        AcceptedLimitation(LimitedAspect.PRICE, "prices appear only in the prose, in too many spellings to parse", verified = "2026-08-25"),
        AcceptedLimitation(LimitedAspect.SOLD_OUT, "nothing in the payload marks a night sold out", verified = "2026-08-25"),
        AcceptedLimitation(LimitedAspect.CANCELLATION, "nothing in the payload marks a night cancelled or moved", verified = "2026-10-02"),
        AcceptedLimitation(
            LimitedAspect.ARTISTS,
            "a night without `ra.co/dj/` links or a block headed `LIVE ACTS` or `DJS` names its acts only on the poster or in the prose",
            verified = "2026-11-25"
        ),
        AcceptedLimitation(LimitedAspect.PROMOTERS, "the collective of a night is named only in its title", verified = "2026-10-13"),
        AcceptedLimitation(LimitedAspect.TICKET_URL, "most nights link no ticket shop, and entry is paid at the door", verified = "2026-12-10"),
        houseGenre = "Techno, House",
        // A `CONCERT:` night plays hip hop or jazz as often as techno (event 14743), so only a club night takes it.
        houseGenreTypes = setOf(EventType.PARTY)
    )
