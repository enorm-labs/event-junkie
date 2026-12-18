package de.norm.events.scraper.darkmatter

import de.norm.events.scraper.AbstractSinglePageWebsiteImporter
import de.norm.events.scraper.AcceptedLimitation
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.LimitedAspect
import de.norm.events.scraper.SecondLanguageListing
import de.norm.events.scraper.VenueLimitations
import org.springframework.stereotype.Component

/**
 * Website importer for DARK MATTER, a Wix site. `/programm` is a page of static text blocks, not a Wix Events widget,
 * and it holds every current run, so one conditional fetch reads the whole programme. Each run is one `EXHIBITION`
 * row from opening to closing day ([DarkMatterOverviewPageScraper]). A run's own page repeats the blurb at length,
 * so it is not fetched. The English site's listing, linked by `hreflang`, gives the second language.
 *
 * The house's concerts and DJ series have appeared only on `/past-events` so far. A series there is one teaser per
 * season, dated by months, so it names no night. A one-off night on `/programm` would be read, as a single day.
 *
 * @see <a href="https://www.darkmatter.berlin/programm">DARK MATTER programme</a>
 */
@Component
class DarkMatterWebsiteImporter(
    htmlFetcher: HtmlFetcher
) : AbstractSinglePageWebsiteImporter(htmlFetcher, "the DARK MATTER programme", DarkMatterOverviewPageScraper()::scrape) {
    override val eventSource: EventSource = EventSource.DARK_MATTER
    override val listsWholeProgramme: Boolean = true
    override val secondLanguage = SecondLanguageListing("en", DarkMatterOverviewPageScraper()::descriptions)
}

val DARK_MATTER_LIMITATIONS =
    VenueLimitations(
        EventSource.DARK_MATTER,
        AcceptedLimitation(LimitedAspect.DOORS_TIME, "a run has opening hours, not doors", verified = "2026-12-18"),
        AcceptedLimitation(LimitedAspect.START_TIME, "the programme gives a run's days, not its opening hours", verified = "2026-12-18"),
        AcceptedLimitation(LimitedAspect.END_TIME, "the programme gives a run's days, not its opening hours", verified = "2026-12-18"),
        AcceptedLimitation(LimitedAspect.PRICE, "prices are only in the ticket shop", verified = "2026-12-18"),
        AcceptedLimitation(LimitedAspect.GENRE, "a run is a light installation, which names no music style", verified = "2026-12-18"),
        AcceptedLimitation(LimitedAspect.ARTISTS, "the programme names the artists only in the blurb", verified = "2026-12-18"),
        AcceptedLimitation(LimitedAspect.PROMOTERS, "the house produces every run itself", verified = "2026-12-18"),
        AcceptedLimitation(LimitedAspect.SOLD_OUT, "the programme states no ticket status", verified = "2026-12-18"),
        AcceptedLimitation(LimitedAspect.CANCELLATION, "the programme has no status, so a cancelled run can only disappear", verified = "2026-12-18")
    )
