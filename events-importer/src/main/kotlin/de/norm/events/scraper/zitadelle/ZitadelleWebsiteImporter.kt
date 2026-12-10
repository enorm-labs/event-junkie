package de.norm.events.scraper.zitadelle

import de.norm.events.scraper.AbstractTwoPageWebsiteImporter
import de.norm.events.scraper.AcceptedLimitation
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.LimitedAspect
import de.norm.events.scraper.ScrapedField
import de.norm.events.scraper.VenueLimitations
import org.springframework.stereotype.Component

/**
 * Website importer for the Zitadelle Spandau, whose programme is the Citadel Music Festival —
 * the open-air concert series that is the fortress's entire event calendar.
 *
 * Reads the `/events` listing (WordPress + Events Manager, in full, no pagination), then
 * follows each card to its `/event/<YYYY-MM-DD-slug>` page for doors time, tour title,
 * description, ticket link, presenters and any change notice. The season is small — under a
 * dozen dates across one summer plus what is announced for the next — so the whole import is
 * one listing fetch and a handful of detail fetches.
 *
 * @see ZitadelleOverviewPageScraper for the listing parser.
 * @see ZitadelleDetailPageScraper for the detail-page parser.
 */
@Component
class ZitadelleWebsiteImporter(
    htmlFetcher: HtmlFetcher
) : AbstractTwoPageWebsiteImporter(htmlFetcher, ZitadelleOverviewPageScraper()::scrape, ZitadelleDetailPageScraper()::scrape) {
    /** The listing types every row a concert; the event page names the category (#2505). */
    override val detailPageOwns: Set<ScrapedField> = setOf(ScrapedField.IMAGE, ScrapedField.EVENT_TYPE, ScrapedField.ARTISTS)

    override val eventSource: EventSource get() = EventSource.ZITADELLE
    override val listsWholeProgramme: Boolean = true
}

val ZITADELLE_LIMITATIONS =
    VenueLimitations(
        EventSource.ZITADELLE,
        AcceptedLimitation(LimitedAspect.GENRE, "the open-air pages name no style", verified = "2026-10-13"),
        AcceptedLimitation(LimitedAspect.PRICE, "the festival pages print no figure; tickets sell through Eventim", verified = "2026-10-13"),
        AcceptedLimitation(
            LimitedAspect.PROMOTERS,
            "the festival credits a promoter only as a hidden taxonomy slug, on some pages, and never as a name",
            verified = "2026-12-10"
        )
    )
