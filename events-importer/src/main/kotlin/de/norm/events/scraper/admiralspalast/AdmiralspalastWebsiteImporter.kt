package de.norm.events.scraper.admiralspalast

import de.norm.events.common.rethrowIfCancelled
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
import org.jsoup.nodes.Document
import org.springframework.stereotype.Component

/**
 * Website importer for Admiralspalast's programme.
 *
 * Contao, nothing machine-readable, so HTML — but not the usual list+detail shape, because
 * **one production page yields many events**. `/veranstaltung/<slug>.html` lists one row per
 * performance, so [AbstractTwoPageWebsiteImporter][de.norm.events.scraper.AbstractTwoPageWebsiteImporter]'s
 * one-entry-to-one-event merge does not fit; [EventImporter] is implemented directly:
 * 1. The A–Z listing via [HtmlFetcher] with conditional-request support — the discovery list.
 * 2. The `eventkategorie` filter pages for each production's category, the only place the
 * venue states one ([resolveGenres]).
 * 3. Each production page's performances via [AdmiralspalastDetailPageScraper].
 *
 * Not on the single-page base's [afterListing][de.norm.events.scraper.AbstractSinglePageWebsiteImporter.afterListing]
 * pass either: the entry page lists productions, not events, and a failed production page must
 * mark the run incomplete, which that pass cannot report.
 *
 * One request per production plus one per category. The per-host throttle keeps the walk
 * polite. A failed production page costs that production's performances for the run, and marks
 * the result incomplete so the stale cleanup does not delete them (#1980).
 *
 * @see AdmiralspalastListingPageScraper for discovery and the categories.
 * @see AdmiralspalastDetailPageScraper for the performances.
 * @see <a href="https://www.admiralspalast.theater/veranstaltungsuebersicht.html">Admiralspalast programme</a>
 */
@Component
class AdmiralspalastWebsiteImporter(
    private val htmlFetcher: HtmlFetcher
) : EventImporter {
    private val logger = KotlinLogging.logger {}

    override val eventSource: EventSource = EventSource.ADMIRALSPALAST
    override val listsWholeProgramme: Boolean = true
    override val fetchesBeyondEntryPage: Boolean = true

    private val listingPageScraper = AdmiralspalastListingPageScraper()
    private val detailPageScraper = AdmiralspalastDetailPageScraper()

    override suspend fun importEvents(
        url: String,
        etag: String?,
        lastModified: String?
    ): ImportResult =
        htmlFetcher.importEntryPage(url, etag, lastModified) { document ->
            val productionUrls = listingPageScraper.scrapeProductionUrls(document, url)
            val genres = resolveGenres(document, url)
            val productions =
                readEach(productionUrls, { "Failed to load the Admiralspalast production page $it, skipping" }) { productionUrl ->
                    detailPageScraper.scrape(htmlFetcher.fetchDocument(productionUrl), productionUrl, genres[productionUrl])
                }
            logger.info { "Scraped ${productions.items.size} performance(s) from ${productionUrls.size} Admiralspalast production(s)" }
            ListingPages(productions.items, productions.complete)
        }

    /**
     * Maps each production URL to the category the venue files it under. The category exists only
     * as a filtered copy of the listing, so each filter page is fetched and every production on it
     * takes that label. A production under several categories keeps the first — built in the
     * venue's alphabetical order, so stable between imports — except that `Konzert` wins over `Comedy`:
     * a sing-along filed under both is a concert (event 16737). A wider "music beats comedy" rule would
     * turn Bodo Wartke's comedy into a concert. A failed filter page costs only its own category.
     */
    private suspend fun resolveGenres(
        listing: Document,
        listingUrl: String
    ): Map<String, String> {
        val genreUrls = listingPageScraper.scrapeGenreUrls(listing, listingUrl)
        val genres = mutableMapOf<String, String>()

        genreUrls.forEach { (genreUrl, label) ->
            @Suppress("TooGenericExceptionCaught") // Intentional: one unreachable category must not fail the import
            try {
                val document = htmlFetcher.fetchDocument(genreUrl)
                listingPageScraper.scrapeProductionUrls(document, genreUrl).forEach { productionUrl ->
                    genres.merge(productionUrl, label) { kept, offered -> if (concertOverComedy(kept, offered)) offered else kept }
                }
            } catch (e: Exception) {
                rethrowIfCancelled()
                logger.warn(e) { "Failed to load the Admiralspalast category page $genreUrl, its productions stay untyped" }
            }
        }

        logger.info { "Resolved a category for ${genres.size} Admiralspalast production(s) from ${genreUrls.size} filter page(s)" }
        return genres
    }

    private fun concertOverComedy(
        kept: String,
        offered: String
    ): Boolean = kept.equals(COMEDY_LABEL, ignoreCase = true) && offered.equals(CONCERT_LABEL, ignoreCase = true)

    private companion object {
        const val COMEDY_LABEL = "Comedy"
        const val CONCERT_LABEL = "Konzert"
    }
}

val ADMIRALSPALAST_LIMITATIONS =
    VenueLimitations(
        EventSource.ADMIRALSPALAST,
        AcceptedLimitation(
            LimitedAspect.ARTISTS,
            "a musical, a ballet or a tribute is billed by the work or the tribute, and the performers appear only in prose",
            verified = "2026-11-15"
        ),
        AcceptedLimitation(
            LimitedAspect.GENRE,
            "the house classifies by staging format (Konzert, Lesung) and names no musical style anywhere",
            verified = "2026-09-30"
        ),
        AcceptedLimitation(LimitedAspect.PRICE, "the house prints no figure; tickets are sold through an Eventim link", verified = "2026-09-30")
    )
