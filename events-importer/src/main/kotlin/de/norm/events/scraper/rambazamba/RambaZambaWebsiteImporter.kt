package de.norm.events.scraper.rambazamba

import de.norm.events.common.BERLIN
import de.norm.events.scraper.AbstractSinglePageWebsiteImporter
import de.norm.events.scraper.AcceptedLimitation
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.LimitedAspect
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.ScrapedField
import de.norm.events.scraper.SecondLanguagePage
import de.norm.events.scraper.SharedPages
import de.norm.events.scraper.VenueLimitations
import org.springframework.stereotype.Component
import java.time.Clock

/**
 * Website importer for the RambaZamba Theater, a server-rendered Kirby site. The Spielplan
 * (`/de/spielplan`) is one page with every announced performance, about two months ahead; it has
 * no JSON-LD and no API.
 *
 * Every performance has a page of its own, but its text is the production's. So one page per
 * production is read, keyed by the slug less its date, and its English twin (`/en/spielplan/…`,
 * linked by `hreflang`) for the translation. A failed page flags its performances. A production
 * whose credit line places it `im Prater` is dropped: the Volksbühne Prater lists the same nights.
 *
 * @see RambaZambaSpielplanScraper for the listing.
 * @see RambaZambaProductionPageScraper for a performance page.
 * @see <a href="https://www.rambazamba-theater.de/de/spielplan">RambaZamba Spielplan</a>
 */
@Component
class RambaZambaWebsiteImporter(
    htmlFetcher: HtmlFetcher,
    /** Clock for the scraper's year inference; override in tests. */
    clock: Clock = Clock.system(BERLIN)
) : AbstractSinglePageWebsiteImporter(htmlFetcher, "RambaZamba", RambaZambaSpielplanScraper(clock)::scrape) {
    override val eventSource: EventSource = EventSource.RAMBAZAMBA

    override val listsWholeProgramme: Boolean = true

    override val doneLine: (kept: Int, listed: Int) -> String = { kept, listed -> "Kept $kept of $listed listed RambaZamba performance(s)" }

    private val productionPageScraper = RambaZambaProductionPageScraper()

    override val sharedPages: SharedPages<RambaZambaProduction> =
        SharedPages(
            productionPageScraper::scrape,
            { production, event -> production.applyTo(event) },
            pageOwns = setOf(ScrapedField.DESCRIPTION),
            key = { event: ScrapedEvent -> RambaZambaSpielplanScraper.productionSlug(event.sourceUrl) },
            secondLanguage = SecondLanguagePage("en", productionPageScraper::description)
        )
}

val RAMBAZAMBA_LIMITATIONS =
    VenueLimitations(
        EventSource.RAMBAZAMBA,
        AcceptedLimitation(LimitedAspect.DOORS_TIME, "the site states one start time per performance", verified = "2026-12-22"),
        AcceptedLimitation(LimitedAspect.END_TIME, "a running time is in the text, not a field", verified = "2026-12-22"),
        AcceptedLimitation(LimitedAspect.PRICE, "the site names no price; the ticket shop sells every ticket", verified = "2026-12-22"),
        AcceptedLimitation(LimitedAspect.PRICE_PRESALE, "the site names no price; the ticket shop sells every ticket", verified = "2026-12-22"),
        AcceptedLimitation(LimitedAspect.PRICE_BOX_OFFICE, "the site names no price; the ticket shop sells every ticket", verified = "2026-12-22"),
        AcceptedLimitation(LimitedAspect.ARTISTS, "a production credits its ensemble and team, not acts to bill", verified = "2026-12-22"),
        AcceptedLimitation(
            LimitedAspect.EVENT_TYPE,
            "the site names no category, so a performance is a show unless its label names karaoke or a party",
            verified = "2026-12-22"
        ),
        AcceptedLimitation(LimitedAspect.TICKET_URL, "a night in the theatre bar links no ticket shop", verified = "2026-12-22"),
        AcceptedLimitation(LimitedAspect.GENRE, "the site names no genre", verified = "2026-12-22"),
        AcceptedLimitation(LimitedAspect.PROMOTERS, "the house produces its own programme", verified = "2026-12-22"),
        AcceptedLimitation(LimitedAspect.SOLD_OUT, "the Spielplan has no sold-out mark; every row links the ticket shop", verified = "2026-12-22")
    )
