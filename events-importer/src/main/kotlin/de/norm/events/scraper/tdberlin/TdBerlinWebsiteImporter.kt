package de.norm.events.scraper.tdberlin

import de.norm.events.scraper.AcceptedLimitation
import de.norm.events.scraper.ApiClient
import de.norm.events.scraper.EventImporter
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.ImportResult
import de.norm.events.scraper.LimitedAspect
import de.norm.events.scraper.ScrapedField
import de.norm.events.scraper.VenueLimitations
import de.norm.events.scraper.enrichFromSharedPages
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.stereotype.Component

/**
 * Website importer for TD Berlin. The Spielplan is paged by month, but `spielplan.ics` lists every
 * announced performance in one response, so the importer reads the feed: the configured URL is the
 * feed. No conditional request, because the play pages are read on every run.
 *
 * All performances of a play link one page, read once for the text, the photo, the prices and each
 * performance's availability. A failed page flags its performances. A film shown in the foyer around another play is
 * dropped by its page's text ([TdBerlinPlay.isFoyerCompanion]). The site has no English version.
 *
 * @see TdBerlinCalendarScraper for the feed.
 * @see TdBerlinPlayPageScraper for a play page.
 * @see <a href="https://td.berlin/spielplan">TD Berlin Spielplan</a>
 */
@Component
class TdBerlinWebsiteImporter(
    private val apiClient: ApiClient,
    private val htmlFetcher: HtmlFetcher
) : EventImporter {
    private val logger = KotlinLogging.logger {}
    private val calendarScraper = TdBerlinCalendarScraper()
    private val playPageScraper = TdBerlinPlayPageScraper()

    override val eventSource: EventSource = EventSource.TD_BERLIN
    override val listsWholeProgramme: Boolean = true
    override val fetchesBeyondEntryPage: Boolean = true

    override suspend fun importEvents(
        url: String,
        etag: String?,
        lastModified: String?
    ): ImportResult {
        val performances = calendarScraper.scrape(apiClient.fetchJson(url))
        val events =
            enrichFromSharedPages(
                htmlFetcher::fetchDocument,
                performances,
                playPageScraper::scrape,
                { play, event -> play.takeUnless { it.isFoyerCompanion }?.applyTo(event) },
                pageOwns = setOf(ScrapedField.DESCRIPTION, ScrapedField.IMAGE, ScrapedField.PRICES)
            )
        logger.info { "Scraped ${events.size} event(s) from TD Berlin" }
        return ImportResult.Success(events = events, etag = null, lastModified = null)
    }
}

val TD_BERLIN_LIMITATIONS =
    VenueLimitations(
        EventSource.TD_BERLIN,
        AcceptedLimitation(LimitedAspect.DOORS_TIME, "the site states one start time per performance", verified = "2026-12-23"),
        AcceptedLimitation(LimitedAspect.END_TIME, "the site states no run time", verified = "2026-12-23"),
        AcceptedLimitation(LimitedAspect.PRICE_BOX_OFFICE, "a play names one price list, not a box-office price", verified = "2026-12-23"),
        AcceptedLimitation(LimitedAspect.ARTISTS, "a play credits its company and team in prose, not acts to bill", verified = "2026-12-23"),
        AcceptedLimitation(LimitedAspect.EVENT_TYPE, "the site names no category, so every performance is a show", verified = "2026-12-23"),
        AcceptedLimitation(LimitedAspect.GENRE, "the site names no genre", verified = "2026-12-23"),
        AcceptedLimitation(LimitedAspect.PROMOTERS, "a visiting company is named in the credit line, not as a promoter", verified = "2026-12-23"),
        AcceptedLimitation(LimitedAspect.PER_EVENT_PAGE, "the site has one page per play, shared by all its performances", verified = "2026-12-23")
    )
