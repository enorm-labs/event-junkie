package de.norm.events.scraper.ballhausost

import de.norm.events.common.BERLIN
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
import java.time.Clock

/**
 * Website importer for the Ballhaus Ost, a WordPress site. The home page lists the whole programme,
 * about six weeks ahead. Each production page is read once for the text, the photo, the room, the
 * run time and the prices, and its English page (`?lang=en`, WPML) for the translation. The REST
 * API's `produktion_basic` records carry no dates, and the JSON-LD is Yoast's page markup only.
 * `robots.txt` allows everything but a plugin's table list.
 *
 * @see BallhausOstProgrammScraper for the home page.
 * @see BallhausOstProductionPageScraper for a production page.
 * @see <a href="https://www.ballhausost.de/">Ballhaus Ost</a>
 */
@Component
class BallhausOstWebsiteImporter(
    htmlFetcher: HtmlFetcher,
    /** Clock for the year the weekday decides; override in tests. */
    clock: Clock = Clock.system(BERLIN)
) : AbstractSinglePageWebsiteImporter(
        htmlFetcher,
        "Ballhaus Ost",
        BallhausOstProgrammScraper(clock).let { scraper ->
            { document, _ -> scraper.scrape(document) }
        }
    ) {
    override val eventSource: EventSource = EventSource.BALLHAUS_OST

    override val listsWholeProgramme: Boolean = true

    private val productionPageScraper = BallhausOstProductionPageScraper()

    override val sharedPages: SharedPages<BallhausOstProduction> =
        SharedPages(
            productionPageScraper::scrape,
            BallhausOstProduction::applyTo,
            pageOwns = setOf(ScrapedField.DESCRIPTION, ScrapedField.IMAGE),
            secondLanguage = SecondLanguagePage("en", productionPageScraper::description)
        )
}

val BALLHAUS_OST_LIMITATIONS =
    VenueLimitations(
        EventSource.BALLHAUS_OST,
        AcceptedLimitation(LimitedAspect.DOORS_TIME, "the site states one start time per performance", verified = "2026-12-22"),
        AcceptedLimitation(LimitedAspect.PRICE_BOX_OFFICE, "the site prints one price scale, read as the regular price and a note", verified = "2026-12-22"),
        AcceptedLimitation(LimitedAspect.SOLD_OUT, "the programme marks no sold-out performance", verified = "2026-12-22"),
        AcceptedLimitation(
            LimitedAspect.ARTISTS,
            "a performance names its company or its maker, not acts to bill; a concert bills its artist",
            verified = "2026-12-22"
        ),
        AcceptedLimitation(LimitedAspect.GENRE, "the site names no genre", verified = "2026-12-22"),
        AcceptedLimitation(LimitedAspect.PROMOTERS, "the house presents the free scene's productions under its own name", verified = "2026-12-22")
    )
