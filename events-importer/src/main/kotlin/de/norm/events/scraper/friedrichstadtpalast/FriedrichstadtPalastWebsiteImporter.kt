package de.norm.events.scraper.friedrichstadtpalast

import de.norm.events.scraper.AcceptedLimitation
import de.norm.events.scraper.EventImporter
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.ImportResult
import de.norm.events.scraper.LimitedAspect
import de.norm.events.scraper.ListingPages
import de.norm.events.scraper.VenueLimitations
import de.norm.events.scraper.importEntryPage
import de.norm.events.scraper.readEach
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.stereotype.Component

/**
 * Website importer for the Friedrichstadt-Palast, a hand-built WordPress theme with no event API.
 * `/gastspiele/` lists every guest show with one ticket button per performance on one page
 * ([FriedrichstadtPalastGastspielePageScraper]). A guest show has no page of its own, so its post
 * anchor (`<a name="99147">`) plus the date is its identity.
 *
 * The house's own Grand Shows play almost daily for a season, so each is one row per run
 * ([FriedrichstadtPalastShowPageScraper]). The menu on `/gastspiele/` links them. A show page lists
 * only the days to come, so a run first starts on the first day listed at its first import, and the
 * upsert keeps that day afterwards.
 *
 * The Young Show is not read: it plays in two winters, and one row would cover the months between them.
 *
 * @see <a href="https://www.palast.berlin/gastspiele/">Friedrichstadt-Palast guest shows</a>
 */
@Component
class FriedrichstadtPalastWebsiteImporter(
    private val htmlFetcher: HtmlFetcher
) : EventImporter {
    private val logger = KotlinLogging.logger {}

    override val eventSource: EventSource = EventSource.FRIEDRICHSTADTPALAST
    override val fetchesBeyondEntryPage: Boolean = true

    private val guestShows = FriedrichstadtPalastGastspielePageScraper()
    private val grandShows = FriedrichstadtPalastShowPageScraper()

    override suspend fun importEvents(
        url: String,
        etag: String?,
        lastModified: String?
    ): ImportResult =
        htmlFetcher.importEntryPage(url, etag, lastModified) { document ->
            val guests = guestShows.scrape(document, url)
            val showUrls = grandShows.showUrls(document)
            if (showUrls.isEmpty()) logger.warn { "The Friedrichstadt-Palast menu on $url links no Grand Show" }
            val shows =
                readEach(showUrls, { "Failed to load the Friedrichstadt-Palast show page $it, skipping" }) { showUrl ->
                    listOfNotNull(grandShows.scrape(htmlFetcher.fetchDocument(showUrl), showUrl))
                }
            logger.info { "Scraped ${guests.size} guest performance(s) and ${shows.items.size} Grand Show run(s) from the Friedrichstadt-Palast" }
            ListingPages(guests + shows.items, shows.complete)
        }
}

val FRIEDRICHSTADTPALAST_LIMITATIONS =
    VenueLimitations(
        EventSource.FRIEDRICHSTADTPALAST,
        AcceptedLimitation(LimitedAspect.ARTISTS, "a tribute evening is billed by its genre and names none of its performers", verified = "2026-10-17"),
        AcceptedLimitation(LimitedAspect.DOORS_TIME, "each ticket button prints one start time", verified = "2026-12-21"),
        AcceptedLimitation(LimitedAspect.START_TIME, "a Grand Show plays at 15:30 or 19:30, so its run has no single start", verified = "2026-12-21"),
        AcceptedLimitation(LimitedAspect.END_TIME, "a guest show prints no end time, and a run has none", verified = "2026-12-21"),
        AcceptedLimitation(LimitedAspect.GENRE, "the page names no style per show", verified = "2026-10-17"),
        AcceptedLimitation(LimitedAspect.PRICE, "a guest show's prices sit with its outside promoter's ticket shop, not on the page", verified = "2026-10-17"),
        AcceptedLimitation(LimitedAspect.PROMOTERS, "the house presents its own revues under its own name", verified = "2026-12-24"),
        AcceptedLimitation(
            LimitedAspect.SOLD_OUT,
            "the guest page states no ticket status, and a Grand Show states it per performance",
            verified = "2026-12-21"
        ),
        AcceptedLimitation(LimitedAspect.CANCELLATION, "the page has no status field, so a cancelled show can only disappear", verified = "2026-10-17"),
        AcceptedLimitation(LimitedAspect.PER_EVENT_PAGE, "a guest show has no page of its own, only an anchor on the list", verified = "2026-10-17")
    )
