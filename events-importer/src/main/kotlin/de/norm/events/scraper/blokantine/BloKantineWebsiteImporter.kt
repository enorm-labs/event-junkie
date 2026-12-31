package de.norm.events.scraper.blokantine

import de.norm.events.common.BERLIN
import de.norm.events.scraper.AbstractTwoPageWebsiteImporter
import de.norm.events.scraper.AcceptedLimitation
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.LimitedAspect
import de.norm.events.scraper.ScrapedField
import de.norm.events.scraper.VenueLimitations
import org.springframework.stereotype.Component
import java.time.Clock

/**
 * Website importer for the B.L.O. Kantine, from the WordPress site of the B.L.O. Ateliers around it.
 *
 * `/veranstaltungen/` is one archive of everything on the site, newest first and 30 to a page, so its first page holds
 * every upcoming event. The WordPress REST API is no source: it carries the publishing date, not the event's.
 * Each upcoming event's own page is read for the text and the tags that decide the scope.
 *
 * An open-air concert in the yard is filed under the Kantine too, because it has the same address and organiser.
 *
 * @see BloKantineOverviewPageScraper for the listing.
 * @see BloKantineDetailPageScraper for the event pages.
 */
@Component
class BloKantineWebsiteImporter(
    htmlFetcher: HtmlFetcher,
    /** Clock for the listing's past-event cutoff; override in tests. */
    clock: Clock = Clock.system(BERLIN)
) : AbstractTwoPageWebsiteImporter(
        htmlFetcher,
        BloKantineOverviewPageScraper(clock)::scrape,
        BloKantineDetailPageScraper()::scrape,
        BloKantineDetailPageScraper()::isOutOfScope
    ) {
    override val eventSource: EventSource = EventSource.BLO_KANTINE

    /** Empty: a row whose page fails is dropped and its stored event spared, never stored from the listing alone. */
    override val detailPageOwns: Set<ScrapedField> = emptySet()
}

val BLO_KANTINE_LIMITATIONS =
    VenueLimitations(
        EventSource.BLO_KANTINE,
        AcceptedLimitation(
            LimitedAspect.EVENT_TYPE,
            "the post tags mark concerts and film nights only, and a post with neither is dropped as a class, a market or an exhibition",
            verified = "2026-12-31"
        ),
        AcceptedLimitation(
            LimitedAspect.ARTISTS,
            "a night with no list of bands and no acts in its title names its players only in prose",
            verified = "2026-12-31"
        ),
        AcceptedLimitation(LimitedAspect.GENRE, "the tags are copied from one post to the next, so they name no reliable style", verified = "2026-12-31"),
        AcceptedLimitation(LimitedAspect.DOORS_TIME, "the times are free text, and some posts print none", verified = "2026-12-31"),
        AcceptedLimitation(LimitedAspect.START_TIME, "the times are free text, and some posts print none", verified = "2026-12-31"),
        AcceptedLimitation(LimitedAspect.END_TIME, "the site states an end only in the prose of a few posts", verified = "2026-12-31"),
        AcceptedLimitation(LimitedAspect.PRICE, "many posts print no price, and only link the presale", verified = "2026-12-31"),
        AcceptedLimitation(LimitedAspect.TICKET_URL, "some nights sell only at the door", verified = "2026-12-31"),
        AcceptedLimitation(LimitedAspect.PROMOTERS, "a presenter is read only from the title, and many posts name it in the text", verified = "2026-12-31")
    )
