package de.norm.events.scraper.ballhausspandau

import de.norm.events.scraper.AcceptedLimitation
import de.norm.events.scraper.EventImporter
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.ImportResult
import de.norm.events.scraper.LimitedAspect
import de.norm.events.scraper.ScrapedField
import de.norm.events.scraper.VenueLimitations
import de.norm.events.scraper.withEventPageOrFlagged
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.Jsoup
import org.springframework.stereotype.Component
import java.net.URI

/**
 * Ballhaus Spandau's `/events/` page renders no events: Tickera's listing widget POSTs `action=tc_filter_events` to
 * `admin-ajax.php` and shows the fragment. The importer sends that POST itself, with the page's own form fields and
 * one page of [PAGE_SIZE] in place of ten, then reads each night's page for the text, price, music and ticket link.
 * The POST carries no validators, so every run reads the whole programme.
 */
@Component
class BallhausSpandauWebsiteImporter(
    private val htmlFetcher: HtmlFetcher
) : EventImporter {
    private val logger = KotlinLogging.logger {}

    override val eventSource: EventSource = EventSource.BALLHAUS_SPANDAU
    override val fetchesBeyondEntryPage: Boolean = true

    private val listingScraper = BallhausSpandauListingScraper()
    private val eventPageScraper = BallhausSpandauEventPageScraper()

    override suspend fun importEvents(
        url: String,
        etag: String?,
        lastModified: String?
    ): ImportResult {
        val fragment = htmlFetcher.postForm(URI(url).resolve(AJAX_PATH).toString(), LISTING_FORM)
        val document = Jsoup.parseBodyFragment(fragment, url)
        val complete = document.selectFirst(".pagination a") == null
        if (!complete) logger.warn { "Ballhaus Spandau lists more than $PAGE_SIZE events; importing the first $PAGE_SIZE" }
        val events =
            listingScraper.scrape(document, url).map { row ->
                withEventPageOrFlagged(htmlFetcher::fetchDocument, row, EVENT_PAGE_OWNS) { page -> eventPageScraper.enrich(row, page) }
            }
        return ImportResult.Success(events = events, etag = null, lastModified = null, complete = complete)
    }

    private companion object {
        const val AJAX_PATH = "/wp-admin/admin-ajax.php"
        const val PAGE_SIZE = 100
        val EVENT_PAGE_OWNS = setOf(ScrapedField.DESCRIPTION, ScrapedField.PRICES, ScrapedField.GENRE, ScrapedField.ARTISTS)

        /** The widget's hidden fields on `/events/`: category 1, upcoming only, oldest first. */
        val LISTING_FORM =
            mapOf(
                "action" to "tc_filter_events",
                "tc_categories" to "1",
                "tc_column_number" to "2",
                "tc_show_excerpt" to "false",
                "tc_show_number_of_posts" to "$PAGE_SIZE",
                "tc_pagination_number" to "1",
                "tc_show_default_featured_image" to "1",
                "tc_show_past_events" to "",
                "tc_order_events_by" to "asc"
            )
    }
}

val BALLHAUS_SPANDAU_LIMITATIONS =
    VenueLimitations(
        EventSource.BALLHAUS_SPANDAU,
        AcceptedLimitation(LimitedAspect.DOORS_TIME, "the site publishes one time per night, the opening", verified = "2026-12-30"),
        AcceptedLimitation(LimitedAspect.ARTISTS, "most nights name no DJ; a page with a line-up line is read", verified = "2026-12-30"),
        AcceptedLimitation(LimitedAspect.GENRE, "only some pages carry a music line; the theme is otherwise in the title", verified = "2026-12-30"),
        AcceptedLimitation(LimitedAspect.EVENT_TYPE, "the venue publishes no categories on its pages; every night is a party", verified = "2026-12-30"),
        AcceptedLimitation(LimitedAspect.PROMOTERS, "the venue presents every night itself", verified = "2026-12-30")
    )
