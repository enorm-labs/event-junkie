package de.norm.events.scraper.sophiensaele

import de.norm.events.scraper.AbstractSinglePageWebsiteImporter
import de.norm.events.scraper.AcceptedLimitation
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.LimitedAspect
import de.norm.events.scraper.ScrapedField
import de.norm.events.scraper.SecondLanguagePage
import de.norm.events.scraper.SharedPages
import de.norm.events.scraper.VenueLimitations
import org.springframework.stereotype.Component

/**
 * Website importer for the Sophiensæle, a Laravel site. The home page (`/de`) lists the whole programme,
 * about two months ahead, and its festival Tanztage Berlin, whose pages sit on `tanztage.sophiensaele.com`.
 * Each production page is read once for its JSON-LD and price scale, and its English page for the
 * translation. `robots.txt` allows everything.
 *
 * @see SophiensaeleProgrammScraper for the listing.
 * @see SophiensaeleProductionPageScraper for the production page.
 * @see <a href="https://sophiensaele.com/de">Sophiensæle</a>
 */
@Component
class SophiensaeleWebsiteImporter(
    htmlFetcher: HtmlFetcher
) : AbstractSinglePageWebsiteImporter(htmlFetcher, "Sophiensæle", SophiensaeleProgrammScraper()::scrape) {
    override val eventSource: EventSource = EventSource.SOPHIENSAELE

    override val listsWholeProgramme: Boolean = true

    private val productionPageScraper = SophiensaeleProductionPageScraper()

    override val sharedPages: SharedPages<SophiensaeleProduction> =
        SharedPages(
            productionPageScraper::scrape,
            SophiensaeleProduction::applyTo,
            pageOwns = setOf(ScrapedField.DESCRIPTION, ScrapedField.IMAGE),
            secondLanguage = SecondLanguagePage("en", productionPageScraper::description)
        )
}

val SOPHIENSAELE_LIMITATIONS =
    VenueLimitations(
        EventSource.SOPHIENSAELE,
        AcceptedLimitation(LimitedAspect.DOORS_TIME, "the site states one start time per performance", verified = "2026-12-22"),
        AcceptedLimitation(LimitedAspect.END_TIME, "a get-together states no run time", verified = "2026-12-22"),
        AcceptedLimitation(LimitedAspect.IMAGE, "a party, a talk or a meet-up shows only the house logo", verified = "2026-12-22"),
        AcceptedLimitation(LimitedAspect.PRICE_BOX_OFFICE, "the site prints one price scale, read as the lowest price and a note", verified = "2026-12-22"),
        AcceptedLimitation(
            LimitedAspect.ARTISTS,
            "a work names its maker in the title, a choreographer, a director or a collective alike",
            verified = "2026-12-22"
        ),
        AcceptedLimitation(LimitedAspect.GENRE, "the site marks a format such as dance or performance, never a genre", verified = "2026-12-22"),
        AcceptedLimitation(LimitedAspect.PROMOTERS, "the house presents the free scene's productions under its own name", verified = "2026-12-22")
    )
