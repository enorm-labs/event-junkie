package de.norm.events.scraper.neukoellneroper

import de.norm.events.scraper.AbstractMonthPagesWebsiteImporter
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
 * Website importer for the Neuköllner Oper, a WordPress site. `/spielplan/` links a page per month,
 * `?month=<n>` with no year, from the current month about four months ahead; each is read. The REST
 * type `play` holds a production's run as text, not its dates, and the site has no JSON-LD.
 *
 * Each production page is read once for its text, its photo and a strapline that can type the
 * night, and its English twin (`/en/performance/<slug>/`, linked by `hreflang`) for the
 * translation. A failed page flags its performances, so the upsert keeps the stored text.
 *
 * @see NeukoellnerOperMonthPageScraper for a month page.
 * @see NeukoellnerOperProductionPageScraper for a production page.
 * @see <a href="https://www.neukoellneroper.de/spielplan/">Neuköllner Oper Spielplan</a>
 */
@Component
class NeukoellnerOperWebsiteImporter(
    htmlFetcher: HtmlFetcher
) : AbstractMonthPagesWebsiteImporter(
        htmlFetcher,
        "Neuköllner Oper",
        "a[href*=/spielplan/?month=]",
        NeukoellnerOperMonthPageScraper()::scrape
    ) {
    override val eventSource: EventSource = EventSource.NEUKOELLNER_OPER

    override val listsWholeProgramme: Boolean = true

    private val productionPageScraper = NeukoellnerOperProductionPageScraper()

    override val sharedPages: SharedPages<NeukoellnerOperProduction> =
        SharedPages(
            productionPageScraper::scrape,
            NeukoellnerOperProduction::applyTo,
            pageOwns = setOf(ScrapedField.DESCRIPTION, ScrapedField.IMAGE),
            secondLanguage = SecondLanguagePage("en", productionPageScraper::description)
        )
}

val NEUKOELLNER_OPER_LIMITATIONS =
    VenueLimitations(
        EventSource.NEUKOELLNER_OPER,
        AcceptedLimitation(LimitedAspect.DOORS_TIME, "the site states one start time per performance", verified = "2026-12-22"),
        AcceptedLimitation(LimitedAspect.END_TIME, "the site states no run time", verified = "2026-12-22"),
        AcceptedLimitation(LimitedAspect.PRICE, "the site names no price; the ticket shop sells every ticket", verified = "2026-12-22"),
        AcceptedLimitation(LimitedAspect.PRICE_PRESALE, "the site names no price; the ticket shop sells every ticket", verified = "2026-12-22"),
        AcceptedLimitation(LimitedAspect.PRICE_BOX_OFFICE, "the site names no price; the ticket shop sells every ticket", verified = "2026-12-22"),
        AcceptedLimitation(LimitedAspect.ARTISTS, "a production credits its team and cast in prose, not acts to bill", verified = "2026-12-22"),
        AcceptedLimitation(
            LimitedAspect.EVENT_TYPE,
            "the site names no category, so a production is music theatre unless its strapline names a concert",
            verified = "2026-12-22"
        ),
        AcceptedLimitation(LimitedAspect.GENRE, "the site names no genre", verified = "2026-12-22"),
        AcceptedLimitation(LimitedAspect.PROMOTERS, "the house presents every performance under its own name", verified = "2026-12-22"),
        AcceptedLimitation(LimitedAspect.PER_EVENT_PAGE, "the site has one page per production, shared by all its performances", verified = "2026-12-22")
    )
