package de.norm.events.scraper.maxxim

import de.norm.events.common.BERLIN
import de.norm.events.scraper.AcceptedLimitation
import de.norm.events.scraper.ApiClient
import de.norm.events.scraper.EventImporter
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.HtmlImport
import de.norm.events.scraper.HtmlImportPipeline
import de.norm.events.scraper.ImportResult
import de.norm.events.scraper.LimitedAspect
import de.norm.events.scraper.VenueLimitations
import de.norm.events.scraper.WixProgrammeReader
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.YearMonth

/**
 * Website importer for MAXXIM's Wix Events programme.
 *
 * The `wix-warmup-data` payload of `/partys` lists the next 18 nights and reports `hasMore: true`. [WixProgrammeReader] reads
 * the rest month by month, from the current one on, because the list does not reach the month's end. Prices and sold-out
 * flags are in both answers, so no `/event-details/<slug>` page is fetched, unlike Loge, whose price appears only there.
 *
 * The 1,700-entry `event-pages-sitemap.xml` is overwhelmingly the archive, so it is not crawled.
 *
 * @see MaxximOverviewPageScraper for the parsing logic.
 * @see <a href="https://www.maxxim-berlin.de/partys">MAXXIM programme</a>
 */
@Component
class MaxximWebsiteImporter(
    htmlFetcher: HtmlFetcher,
    apiClient: ApiClient,
    /** For the month the walk starts at; override in tests. */
    private val clock: Clock = Clock.system(BERLIN)
) : EventImporter {
    private val pipeline = HtmlImportPipeline(htmlFetcher, KotlinLogging.logger {})
    private val programmeReader = WixProgrammeReader(apiClient, EventSource.MAXXIM)
    private val overviewScraper = MaxximOverviewPageScraper()

    override val eventSource: EventSource = EventSource.MAXXIM
    override val listsWholeProgramme: Boolean = true
    override val fetchesBeyondEntryPage: Boolean = true

    override suspend fun importEvents(
        url: String,
        etag: String?,
        lastModified: String?
    ): ImportResult =
        pipeline.run(
            HtmlImport(
                entry = HtmlImport.Entry.Conditional(),
                readListing = ::readListing,
                listedLine = { count -> "Scraped $count event(s) from MAXXIM" }
            ),
            url,
            etag,
            lastModified
        )

    private suspend fun readListing(
        document: Document,
        url: String
    ): HtmlImport.Listing {
        val programme = programmeReader.read(document, url) { YearMonth.now(clock) }
        return HtmlImport.Listing(overviewScraper.scrapeEvents(programme.items, url), programme.complete)
    }
}

val MAXXIM_LIMITATIONS =
    VenueLimitations(
        EventSource.MAXXIM,
        AcceptedLimitation(LimitedAspect.EVENT_TYPE, "the club publishes no categories; every night is a DJ dance party", verified = "2026-09-30"),
        AcceptedLimitation(LimitedAspect.PROMOTERS, "the venue presents every night itself", verified = "2026-10-13"),
        AcceptedLimitation(
            LimitedAspect.PRICE,
            "a night the club does not ticket shows no figure; a ticketed night's price is the Wix checkout total",
            verified = "2026-12-11"
        ),
        AcceptedLimitation(
            LimitedAspect.TICKET_URL,
            "the site sells tickets in a Wix in-page checkout with no link of its own (the shape `A_TRANE` uses)",
            verified = "2026-10-22"
        ),
        AcceptedLimitation(
            LimitedAspect.ARTISTS,
            "only a name the prose prefixes `DJ` or `DJane` is billed, not a partner or host named without it",
            verified = "2026-11-10"
        ),
        houseGenre = "Disco, Charts"
    )
