package de.norm.events.scraper.komoedie

import de.norm.events.scraper.AcceptedLimitation
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.LimitedAspect
import de.norm.events.scraper.VenueLimitations
import org.springframework.stereotype.Component

/**
 * The Komödie's guest season in the Ernst-Reuter-Saal at the Rathaus Reinickendorf, which ends on
 * 10 January 2027. After that the month pages name no row here, and the source reads nothing until
 * the house plays the hall again.
 */
@Component
class KomoedieErnstReuterSaalWebsiteImporter(
    htmlFetcher: HtmlFetcher
) : KomoedieStageImporter(htmlFetcher, "Komödie im Ernst-Reuter-Saal", KomoedieStage.ERNST_REUTER_SAAL)

val KOMOEDIE_ERNST_REUTER_SAAL_LIMITATIONS =
    VenueLimitations(
        EventSource.KOMOEDIE_ERNST_REUTER_SAAL,
        AcceptedLimitation(LimitedAspect.DOORS_TIME, "the site states one start time per performance", verified = "2026-12-24"),
        AcceptedLimitation(LimitedAspect.END_TIME, "the site states an end only for a few special performances", verified = "2026-12-24"),
        AcceptedLimitation(LimitedAspect.PRICE_BOX_OFFICE, "the site states one price range per performance, not a box-office price", verified = "2026-12-24"),
        AcceptedLimitation(
            LimitedAspect.ARTISTS,
            "a play names its cast, not acts to bill; only a special night bills the performers its teaser names",
            verified = "2026-12-25"
        ),
        AcceptedLimitation(
            LimitedAspect.EVENT_TYPE,
            "the site names no category, so the type comes from words in the billing, and a night without one is typed a show",
            verified = "2026-12-24"
        ),
        AcceptedLimitation(LimitedAspect.GENRE, "the site names no genre", verified = "2026-12-24"),
        AcceptedLimitation(LimitedAspect.PROMOTERS, "the house presents every performance under its own name", verified = "2026-12-24"),
        AcceptedLimitation(LimitedAspect.PER_EVENT_PAGE, "the site has one page per production, shared by all its performances", verified = "2026-12-24")
    )
