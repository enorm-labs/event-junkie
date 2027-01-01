package de.norm.events.scraper.showfenster

import de.norm.events.common.BERLIN
import de.norm.events.event.EventType
import de.norm.events.scraper.AcceptedLimitation
import de.norm.events.scraper.ApiClient
import de.norm.events.scraper.EventImporter
import de.norm.events.scraper.EventPageReader
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.HtmlImport
import de.norm.events.scraper.HtmlImportPipeline
import de.norm.events.scraper.ImportResult
import de.norm.events.scraper.LimitedAspect
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.ScrapedField
import de.norm.events.scraper.VenueLimitations
import de.norm.events.scraper.WixProgrammeReader
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.LocalDate

/**
 * Website importer for Showfenster Theater, a Wix site whose calendar page carries one month in its warmup JSON.
 *
 * The page's payload ends about the 15th of the next month, and says `hasMore: false` all the same (#7861).
 * [WixProgrammeReader] reads the later months. The home page's list widget is no way round it: it stops at 20 nights.
 *
 * An upcoming concert's own Wix page is read too, because its full text can name the players where the calendar's title
 * names a work (#5238). A page that fails keeps the stored lineup. The Eventfrog page is another site and is not fetched.
 *
 * @see ShowfensterOverviewPageScraper for the calendar.
 * @see ShowfensterEventPageScraper for a concert's page.
 */
@Component
class ShowfensterWebsiteImporter(
    htmlFetcher: HtmlFetcher,
    apiClient: ApiClient,
    /** For the past-night cutoff on concert pages; override in tests. */
    private val clock: Clock = Clock.system(BERLIN)
) : EventImporter {
    private val pipeline = HtmlImportPipeline(htmlFetcher, KotlinLogging.logger {})
    private val programmeReader = WixProgrammeReader(apiClient, EventSource.SHOWFENSTER)
    private val calendarScraper = ShowfensterOverviewPageScraper()

    override val eventSource: EventSource = EventSource.SHOWFENSTER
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
                listedLine = { count -> "Scraped $count event(s) from Showfenster Theater" },
                eventPages =
                    HtmlImport.EventPages.Enrich(
                        reader = EventPageReader.enriching(ShowfensterEventPageScraper()::enrich),
                        hasEventPage = ::isUpcomingConcert,
                        owns = setOf(ScrapedField.ARTISTS)
                    )
            ),
            url,
            etag,
            lastModified
        )

    private fun isUpcomingConcert(event: ScrapedEvent): Boolean = event.eventType == EventType.CONCERT.name && !event.eventDate.isBefore(LocalDate.now(clock))

    private suspend fun readListing(
        document: Document,
        url: String
    ): HtmlImport.Listing {
        // The page carries its own month, so the walk starts at the next one.
        val programme = programmeReader.read(document, url) { shown -> shown?.plusMonths(1) }
        return HtmlImport.Listing(calendarScraper.scrapeEvents(programme.items, url), programme.complete)
    }
}

val SHOWFENSTER_LIMITATIONS =
    VenueLimitations(
        EventSource.SHOWFENSTER,
        AcceptedLimitation(LimitedAspect.SUBTITLE, "the calendar gives each event a title and one short text", verified = "2026-10-08"),
        AcceptedLimitation(
            LimitedAspect.PRICE,
            "a night sold on Eventfrog prints its price there, and the calendar text names one only for some nights",
            verified = "2027-01-01"
        ),
        AcceptedLimitation(LimitedAspect.DOORS_TIME, "the calendar gives a start and an end time, no doors time", verified = "2026-10-08"),
        AcceptedLimitation(
            LimitedAspect.ARTISTS,
            "a concert bills the players its page lists under 'Es spielen', else its title's act, as comedy and shows do; " +
                "a reading bills a duo by surnames, a house format names its bill in the text only once it is set, and quizzes and the open stage name none",
            verified = "2027-01-01"
        ),
        AcceptedLimitation(
            LimitedAspect.GENRE,
            "only a concert's text or category names a style; comedy, readings and shows carry none",
            verified = "2027-01-01"
        ),
        AcceptedLimitation(LimitedAspect.PROMOTERS, "the venue presents every night itself", verified = "2026-10-13")
    )
