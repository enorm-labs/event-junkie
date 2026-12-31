package de.norm.events.scraper.schaubuehne

import de.norm.events.scraper.AcceptedLimitation
import de.norm.events.scraper.EventImporter
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.ImportResult
import de.norm.events.scraper.LimitedAspect
import de.norm.events.scraper.ListingPage
import de.norm.events.scraper.ScrapedField
import de.norm.events.scraper.SecondLanguagePage
import de.norm.events.scraper.VenueLimitations
import de.norm.events.scraper.enrichFromSharedPages
import de.norm.events.scraper.walkListingPages
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.springframework.stereotype.Component
import java.net.URI

/**
 * Website importer for the Schaubühne. The Spielplan page (`/de/spielplan/programm.html`) is a shell: its
 * script POSTs `?ajax=1&offset=N&letzterTermin=T` for one month at a time, passing on the timestamp of the
 * last performance it got (`div.letzterTermin`), until the answer is `ende erreicht.`. The importer walks
 * the months the same way, about three a season ahead (ADR-007 §Pagination, #331).
 *
 * All performances of a production link one page, read once for the text and the image, and its English
 * page for the translation. The site throttles a client with 429 and `Retry-After`, so its host is spaced
 * in `application.yaml`. `robots.txt` disallows only the CMS's own folders.
 *
 * @see SchaubuehneSpielplanScraper for a month.
 * @see SchaubuehneProductionPageScraper for the production page.
 * @see <a href="https://www.schaubuehne.de/de/spielplan/programm.html">Schaubühne Spielplan</a>
 */
@Component
class SchaubuehneWebsiteImporter(
    private val htmlFetcher: HtmlFetcher
) : EventImporter {
    private val logger = KotlinLogging.logger {}

    override val eventSource: EventSource = EventSource.SCHAUBUEHNE

    override val fetchesBeyondEntryPage: Boolean = true

    private val spielplanScraper = SchaubuehneSpielplanScraper()
    private val productionPageScraper = SchaubuehneProductionPageScraper()

    override suspend fun importEvents(
        url: String,
        etag: String?,
        lastModified: String?
    ): ImportResult {
        val programme = url.substringBefore('?')
        // The fragment's links are relative to the base the full page declares: `/de/`, not the Spielplan's folder.
        val base = URI(programme).resolve("../").toString()
        val fetch: suspend (String) -> Document = { month -> fragment(month, base) }
        val first = monthUrl(programme, 0, FIRST_MONTH)
        val listing =
            walkListingPages(eventSource, fetch(first), first, MAX_MONTHS, fetch) { document, monthUrl ->
                val events = spielplanScraper.scrape(document, monthUrl)
                ListingPage(events, nextMonth(document, monthUrl, programme).takeIf { events.isNotEmpty() })
            }
        logger.info { "Scraped ${listing.items.size} Schaubühne performance(s) in ${listing.pages} request(s)" }
        val events =
            enrichFromSharedPages(
                htmlFetcher::fetchDocument,
                listing.items,
                productionPageScraper::scrape,
                SchaubuehneProduction::applyTo,
                pageOwns = setOf(ScrapedField.DESCRIPTION, ScrapedField.IMAGE),
                secondLanguage = SecondLanguagePage("en", { it }, productionPageScraper::description, productionPageScraper::englishPage)
            )
        return ImportResult.Success(events = events, etag = null, lastModified = null, complete = listing.complete)
    }

    private suspend fun fragment(
        url: String,
        base: String
    ): Document = Jsoup.parse(htmlFetcher.postForm(url, emptyMap()), base)

    private companion object {
        /** The timestamp the site's script sends for the first month. */
        const val FIRST_MONTH = "0"

        /** A runaway guard: the site announces about three months. */
        const val MAX_MONTHS = 12
        val OFFSET = Regex("""[?&]offset=(\d+)""")

        fun monthUrl(
            programme: String,
            offset: Int,
            lastPerformance: String
        ): String = "$programme?ajax=1&offset=$offset&letzterTermin=$lastPerformance"

        /** The month after [document], or null when it names no last performance. */
        fun nextMonth(
            document: Document,
            monthUrl: String,
            programme: String
        ): String? {
            val last = document.selectFirst("div.letzterTermin")?.text()?.takeIf { it.isNotBlank() } ?: return null
            val offset =
                OFFSET
                    .find(monthUrl)
                    ?.groupValues
                    ?.get(1)
                    ?.toInt() ?: return null
            return monthUrl(programme, offset + 1, last)
        }
    }
}

val SCHAUBUEHNE_LIMITATIONS =
    VenueLimitations(
        EventSource.SCHAUBUEHNE,
        AcceptedLimitation(LimitedAspect.DESCRIPTION, "the page of a reading or a book launch often has no text yet", verified = "2026-12-22"),
        AcceptedLimitation(LimitedAspect.DOORS_TIME, "the site states one start time per performance", verified = "2026-12-22"),
        AcceptedLimitation(LimitedAspect.END_TIME, "a talk or a reading states its start only", verified = "2026-12-22"),
        AcceptedLimitation(LimitedAspect.IMAGE, "the page of a new production has no photo yet", verified = "2026-12-31"),
        AcceptedLimitation(LimitedAspect.PRICE, "neither the programme nor the production page prints a price", verified = "2026-12-22"),
        AcceptedLimitation(LimitedAspect.TICKET_URL, "a sold-out performance links no shop", verified = "2026-12-22"),
        AcceptedLimitation(
            LimitedAspect.ARTISTS,
            "a play credits its author and director, and the ensemble's cast is on the production page only",
            verified = "2026-12-22"
        ),
        AcceptedLimitation(LimitedAspect.GENRE, "the site marks a format, never a genre", verified = "2026-12-22"),
        AcceptedLimitation(LimitedAspect.PROMOTERS, "the house produces its own programme", verified = "2026-12-22")
    )
