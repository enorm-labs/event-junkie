package de.norm.events.scraper.deutscheoper

import de.norm.events.common.BERLIN
import de.norm.events.scraper.AcceptedLimitation
import de.norm.events.scraper.ApiClient
import de.norm.events.scraper.EventImporter
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.ImportResult
import de.norm.events.scraper.LimitedAspect
import de.norm.events.scraper.ListingPage
import de.norm.events.scraper.VenueLimitations
import de.norm.events.scraper.pageNumber
import de.norm.events.scraper.walkListingPages
import de.norm.events.scraper.withQueryParameter
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.stereotype.Component
import java.net.URI
import java.time.Clock
import java.time.LocalDate

/**
 * Website importer for the Deutsche Oper Berlin, a culturebase site. The calendar page renders its list in the browser
 * from `/de_DE/event.json`, which answers 20 performances a page from `date_from` on. The whole calendar is read, every
 * stage, because the club nights play in the Foyer and the Großes Haus; the scraper keeps the house's own stages. The
 * importer walks `p=1, 2, …` until the pager says `IsLastPage`, because a page past the end repeats the last one.
 *
 * @see DeutscheOperCalendarScraper for the parsing and the scope filter.
 * @see <a href="https://deutscheoperberlin.de/de_DE/calendar">Deutsche Oper Berlin calendar</a>
 */
@Component
class DeutscheOperWebsiteImporter(
    private val apiClient: ApiClient,
    /** Today, for `date_from`; override in tests. */
    private val clock: Clock = Clock.system(BERLIN)
) : EventImporter {
    override val eventSource: EventSource = EventSource.DEUTSCHE_OPER_BERLIN

    private val logger = KotlinLogging.logger {}
    private val scraper = DeutscheOperCalendarScraper()

    override suspend fun importEvents(
        url: String,
        etag: String?,
        lastModified: String?
    ): ImportResult {
        val firstUrl = firstPageUrl(url)
        val fetch: suspend (String) -> DeutscheOperCalendarPage = { pageUrl ->
            checkNotNull(scraper.scrape(apiClient.fetchJson(pageUrl), url)) { "Deutsche Oper calendar page is not the calendar's JSON: $pageUrl" }
        }
        val walked =
            walkListingPages(eventSource, fetch(firstUrl), firstUrl, MAX_PAGES, fetch) { page, pageUrl ->
                ListingPage(page.events, if (page.last) null else pageUrl.withQueryParameter(PAGE, pageUrl.pageNumber(PAGE) + 1))
            }
        val events = walked.items.distinctBy { it.sourceId }
        logger.info { "Scraped ${events.size} event(s) from the Deutsche Oper Berlin over ${walked.pages} calendar page(s)" }
        return ImportResult.Success(events = events, etag = null, lastModified = null, complete = walked.complete)
    }

    private fun firstPageUrl(url: String): String =
        URI(url).resolve(FEED).toString() +
            "?current_page=calendar&location=alle&category=alle&date_from=${LocalDate.now(clock)}&$PAGE=1"

    private companion object {
        const val FEED = "event.json"
        const val PAGE = "p"

        /** Twenty performances a page, twice the house's season. */
        const val MAX_PAGES = 30
    }
}

val DEUTSCHE_OPER_BERLIN_LIMITATIONS =
    VenueLimitations(
        EventSource.DEUTSCHE_OPER_BERLIN,
        AcceptedLimitation(LimitedAspect.DOORS_TIME, "the calendar gives one start time per performance", verified = "2026-12-17"),
        AcceptedLimitation(
            LimitedAspect.IMAGE,
            "the calendar feed carries no picture for some jazz and club nights; only the production page shows one",
            verified = "2026-12-18"
        ),
        AcceptedLimitation(
            LimitedAspect.PRICE,
            "a Glam Night admits on the evening's opera ticket, and a Late Night prints no price before its presale opens",
            verified = "2026-12-18"
        ),
        AcceptedLimitation(
            LimitedAspect.PROMOTERS,
            "the house presents its own nights, and the feed names a partner only in its co-production line, which is read",
            verified = "2026-12-18"
        ),
        AcceptedLimitation(
            LimitedAspect.ARTISTS,
            "only the Cantadoras titles name their singers; the other concerts name a programme and the club nights no DJ",
            verified = "2026-12-17"
        ),
        AcceptedLimitation(
            LimitedAspect.GENRE,
            "the house files most nights under a broad category such as Klassik or Sonstige Musik, not a style",
            verified = "2026-12-17"
        )
    )
