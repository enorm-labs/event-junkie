package de.norm.events.scraper.downstairs

import de.norm.events.scraper.AcceptedLimitation
import de.norm.events.scraper.EventImporter
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.ImportResult
import de.norm.events.scraper.LimitedAspect
import de.norm.events.scraper.ListingPage
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.VenueLimitations
import de.norm.events.scraper.enrichFromSharedPages
import de.norm.events.scraper.walkListingPages
import de.norm.events.scraper.withQueryParameter
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.springframework.stereotype.Component

/**
 * Website importer for the Downstairs Comedy Club in Mitte, Felix Lobrecht's club, from its
 * tickettoaster shop.
 *
 * The shop's `/tickets` page is an empty shell: the list arrives in the `tickets` Turbo frame,
 * which the shop renders only for a request carrying the `Turbo-Frame` header
 * ([HtmlFetcher.fetchTurboFrame]). The configured URL is that frame's source with `limit=100`;
 * a page that offers more names the next `page` in its form, so the walk reads two pages today.
 * The frame sends no validators, so every run reads it.
 *
 * Each performance's ticket page is then read for the text, image, doors and price tiers. Not once
 * per show: the nights of one title differ in time and tiers (Allstars at 18:00 and 20:00, and on
 * New Year's Eve). A failed page leaves the list's fields, flagged so the upsert keeps what it stored.
 * A show sold elsewhere takes the other seller's text and stays flagged, so it keeps its stored image,
 * doors and price. A show sold through rausgegangen redirects there, and rausgegangen bars crawlers in
 * `robots.txt` (#5403). The scraper client refuses that hop (#5417), so that night keeps only its list row.
 *
 * It implements [EventImporter] directly because every list page is read through `fetchTurboFrame`.
 * `AbstractSinglePageWebsiteImporter` reads its entry page and its later listing pages without the `Turbo-Frame` header,
 * and stores the entry page's validators.
 *
 * @see DownstairsTicketListScraper for the list.
 * @see <a href="https://www.downstairscomedy.shop/tickets">Downstairs tickets</a>
 */
@Component
class DownstairsWebsiteImporter(
    private val htmlFetcher: HtmlFetcher
) : EventImporter {
    private val logger = KotlinLogging.logger {}

    override val eventSource: EventSource = EventSource.DOWNSTAIRS
    override val fetchesBeyondEntryPage: Boolean = true

    private val listScraper = DownstairsTicketListScraper()
    private val ticketScraper = DownstairsTicketPageScraper()

    override suspend fun importEvents(
        url: String,
        etag: String?,
        lastModified: String?
    ): ImportResult {
        val fetch: suspend (String) -> Document = { htmlFetcher.fetchTurboFrame(it, FRAME) }
        val walked =
            walkListingPages(eventSource, fetch(url), url, MAX_PAGES, fetch) { document, pageUrl ->
                ListingPage(listScraper.scrape(document, pageUrl), listScraper.nextPage(document)?.let { url.withQueryParameter("page", it) })
            }
        val events = enrichFromTicketPages(walked.items.distinctBy { it.sourceId })
        logger.info { "Scraped ${events.size} Downstairs performance(s) across ${walked.pages} page(s)" }
        return ImportResult.Success(events = events, etag = null, lastModified = null, complete = walked.complete)
    }

    private suspend fun enrichFromTicketPages(events: List<ScrapedEvent>): List<ScrapedEvent> =
        enrichFromSharedPages(htmlFetcher::fetchDocument, events, ticketScraper::scrape, { show, event ->
            if (show.soldElsewhere) {
                event.copy(description = show.description, detailUnavailable = true)
            } else {
                event.copy(
                    description = show.description,
                    imageUrl = show.imageUrl,
                    pricePresale = show.price,
                    priceNote = show.priceNote,
                    doorsTime = show.doorsTime
                )
            }
        })
            .also { enriched ->
                val elsewhere = enriched.count { it.detailUnavailable && it.description != null }
                if (elsewhere > 0) logger.info { "Read only the text of $elsewhere Downstairs performance(s) sold by another seller" }
            }

    private companion object {
        const val FRAME = "tickets"

        /** A runaway guard on the page walk; the list runs to two pages. */
        const val MAX_PAGES = 10
    }
}

val DOWNSTAIRS_LIMITATIONS =
    VenueLimitations(
        EventSource.DOWNSTAIRS,
        AcceptedLimitation(
            LimitedAspect.PRICE,
            "a show another seller sells (rausgegangen, eventim, biletkartina) gives at most that seller's text, so the night keeps no price",
            verified = "2026-12-08"
        ),
        AcceptedLimitation(
            LimitedAspect.DESCRIPTION,
            "a show another seller sells (rausgegangen, eventim, biletkartina) gives at most that seller's text, so the night can have no text",
            verified = "2026-12-08"
        ),
        AcceptedLimitation(
            LimitedAspect.IMAGE,
            "a show another seller sells (rausgegangen, eventim, biletkartina) gives at most that seller's text, so the night has no image",
            verified = "2026-12-08"
        ),
        AcceptedLimitation(
            LimitedAspect.DOORS_TIME,
            "a show another seller sells (rausgegangen, eventim, biletkartina) gives at most that seller's text, so the night has no doors",
            verified = "2026-12-08"
        ),
        AcceptedLimitation(LimitedAspect.END_TIME, "the shop gives every performance the same 6 a.m. end", verified = "2026-10-03"),
        AcceptedLimitation(LimitedAspect.ARTISTS, "the club's own nights bill a format, and the comedians appear only in prose", verified = "2026-10-03"),
        AcceptedLimitation(LimitedAspect.GENRE, "the shop names no genre", verified = "2026-10-03"),
        AcceptedLimitation(LimitedAspect.PROMOTERS, "the club presents every show itself", verified = "2026-10-03")
    )
