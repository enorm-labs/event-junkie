package de.norm.events.scraper.komoedie

import de.norm.events.scraper.AbstractSinglePageWebsiteImporter
import de.norm.events.scraper.AcceptedLimitation
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.LimitedAspect
import de.norm.events.scraper.ScrapedField
import de.norm.events.scraper.SharedPages
import de.norm.events.scraper.VenueLimitations
import de.norm.events.scraper.blankToNull
import org.jsoup.nodes.Document
import org.springframework.stereotype.Component

/**
 * Website importer for one [KomoedieStage] of the Komödie am Kurfürstendamm, a STAGENET site.
 * `/spielplan/index.html` shows the current month, and each month page links the next
 * (`a.monat_vor`), about a year ahead; the last has no link. A month the house is dark (February to
 * April 2027, before the new building opens) is an empty page in the chain. The site has no API,
 * feed or JSON-LD.
 *
 * Every stage's source reads the same chain and keeps the rows of its own stage. Each production
 * page is read once for its text, its photo and a strapline that can type the night
 * (`Musikalische Lesung`). A failed page flags its performances, so the upsert keeps the stored
 * text. The site has no English pages.
 *
 * @see KomoedieMonthPageScraper for a month page.
 * @see KomoedieProductionPageScraper for a production page.
 * @see <a href="https://www.komoedie-berlin.de/spielplan/index.html">Komödie Spielplan</a>
 */
open class KomoedieStageImporter(
    htmlFetcher: HtmlFetcher,
    venueName: String,
    stage: KomoedieStage
) : AbstractSinglePageWebsiteImporter(htmlFetcher, venueName, KomoedieMonthPageScraper(stage)::scrape) {
    final override val eventSource: EventSource = stage.eventSource

    final override val listsWholeProgramme: Boolean = true

    /** About thirteen months, with room for a season the house publishes early. */
    final override val maxListingPages: Int = 18

    final override fun nextListingPage(
        document: Document,
        url: String
    ): String? = document.selectFirst("a.monat_vor[href]")?.absUrl("href")?.blankToNull()

    final override val sharedPages: SharedPages<KomoedieProduction> =
        SharedPages(
            KomoedieProductionPageScraper()::scrape,
            KomoedieProduction::applyTo,
            pageOwns = setOf(ScrapedField.DESCRIPTION, ScrapedField.IMAGE)
        )
}

/** The Komödie's own house on the Kurfürstendamm, from its reopening in May 2027. */
@Component
class KomoedieWebsiteImporter(
    htmlFetcher: HtmlFetcher
) : KomoedieStageImporter(htmlFetcher, "Komödie am Kurfürstendamm", KomoedieStage.KURFUERSTENDAMM)

val KOMOEDIE_AM_KURFUERSTENDAMM_LIMITATIONS =
    VenueLimitations(
        EventSource.KOMOEDIE_AM_KURFUERSTENDAMM,
        AcceptedLimitation(LimitedAspect.DOORS_TIME, "the site states one start time per performance", verified = "2026-12-22"),
        AcceptedLimitation(LimitedAspect.END_TIME, "the site states an end only for a few special performances", verified = "2026-12-22"),
        AcceptedLimitation(LimitedAspect.PRICE_BOX_OFFICE, "the site states one price range per performance, not a box-office price", verified = "2026-12-22"),
        AcceptedLimitation(
            LimitedAspect.ARTISTS,
            "a play names its cast, not acts to bill; only a special night bills the performers its teaser names",
            verified = "2026-12-25"
        ),
        AcceptedLimitation(
            LimitedAspect.EVENT_TYPE,
            "the site names no category, so the type comes from words in the billing, and a night without one is typed a show",
            verified = "2026-12-22"
        ),
        AcceptedLimitation(LimitedAspect.GENRE, "the site names no genre", verified = "2026-12-22"),
        AcceptedLimitation(LimitedAspect.PROMOTERS, "the house presents every performance under its own name", verified = "2026-12-22"),
        AcceptedLimitation(LimitedAspect.PER_EVENT_PAGE, "the site has one page per production, shared by all its performances", verified = "2026-12-22")
    )
