package de.norm.events.scraper.kwinstitute

import de.norm.events.scraper.AbstractTwoPageWebsiteImporter
import de.norm.events.scraper.AcceptedLimitation
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.LimitedAspect
import de.norm.events.scraper.SecondLanguagePage
import de.norm.events.scraper.VenueLimitations
import org.springframework.stereotype.Component

/**
 * Website importer for KW Institute for Contemporary Art, a server-rendered site by Systemantics
 * with no feed and no JSON-LD.
 *
 * `/en/events` lists the house programme on one page, with no paging. `/de/api/dates.json` names
 * the days that have events, and they matched the list when the importer was written. Whether a
 * longer programme is cut off is unproven, so `listsWholeProgramme` stays off. Each event page adds the
 * description, the photo, the room and the admission line.
 *
 * The site is English and German. The language switch links the German event page without an
 * `hreflang`, so [SecondLanguagePage] finds it by the menu link: one more request per event.
 *
 * @see <a href="https://www.kw-berlin.de/en/events">KW – Events</a>
 */
@Component
class KwInstituteWebsiteImporter(
    htmlFetcher: HtmlFetcher
) : AbstractTwoPageWebsiteImporter(htmlFetcher, KwInstituteOverviewPageScraper()::scrape, KwInstituteDetailPageScraper()::scrape) {
    override val eventSource: EventSource = EventSource.KW_INSTITUTE

    override val secondLanguage =
        SecondLanguagePage(
            hreflang = "de",
            rewriteUrl = { it },
            description = KwInstituteDetailPageScraper()::description,
            locate = { it.selectFirst("a.menu__link[href^=/de/]")?.absUrl("href")?.ifEmpty { null } }
        )
}

val KW_INSTITUTE_LIMITATIONS =
    VenueLimitations(
        EventSource.KW_INSTITUTE,
        AcceptedLimitation(LimitedAspect.GENRE, "the house labels a format such as concert or talk, never a genre", verified = "2026-12-30"),
        AcceptedLimitation(LimitedAspect.PROMOTERS, "the house presents its programme itself", verified = "2026-12-30")
    )
