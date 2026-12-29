package de.norm.events.scraper.klubhausludwigsfelde

import de.norm.events.scraper.AbstractSinglePageWebsiteImporter
import de.norm.events.scraper.AcceptedLimitation
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.LimitedAspect
import de.norm.events.scraper.VenueLimitations
import org.springframework.stereotype.Component

/**
 * Website importer for the Klubhaus Ludwigsfelde, a Wix site. The `/programmuebersicht` repeater
 * is bound to a CMS collection, and the page's warmup JSON carries every record of it, a year
 * ahead ([KlubhausLudwigsfeldeOverviewPageScraper]). One conditional fetch per run reads the
 * whole programme. The event pages show the same record's fields, so they are never fetched, and
 * neither are the ticket links.
 *
 * @see <a href="https://www.klubhaus-ludwigsfelde.de/programmuebersicht">Klubhaus Ludwigsfelde</a>
 */
@Component
class KlubhausLudwigsfeldeWebsiteImporter(
    htmlFetcher: HtmlFetcher
) : AbstractSinglePageWebsiteImporter(htmlFetcher, "the Klubhaus Ludwigsfelde programme", KlubhausLudwigsfeldeOverviewPageScraper()::scrape) {
    override val eventSource: EventSource = EventSource.KLUBHAUS_LUDWIGSFELDE
    override val listsWholeProgramme: Boolean = true
}

val KLUBHAUS_LUDWIGSFELDE_LIMITATIONS =
    VenueLimitations(
        EventSource.KLUBHAUS_LUDWIGSFELDE,
        AcceptedLimitation(LimitedAspect.GENRE, "the house names a format such as Konzert or Party, not a style", verified = "2026-12-14"),
        AcceptedLimitation(LimitedAspect.DOORS_TIME, "a guest production's record often leaves the doors field empty", verified = "2026-12-14"),
        AcceptedLimitation(LimitedAspect.PRICE, "a talk or a Live in Lu night often names no price; the ticket shop holds it", verified = "2026-12-14"),
        AcceptedLimitation(LimitedAspect.PROMOTERS, "a night the town presents names no outside promoter", verified = "2026-12-14"),
        AcceptedLimitation(LimitedAspect.SOLD_OUT, "the site states no ticket status", verified = "2026-12-14"),
        AcceptedLimitation(LimitedAspect.CANCELLATION, "the collection has no status field, so a cancelled date can only disappear", verified = "2026-12-14"),
        AcceptedLimitation(LimitedAspect.END_TIME, "the site prints an end only for a daytime fair", verified = "2026-12-14"),
        AcceptedLimitation(
            LimitedAspect.ARTISTS,
            "many nights are not gigs (a slide-show talk, wrestling, a musical production) and name no act",
            verified = "2026-12-29"
        )
    )
