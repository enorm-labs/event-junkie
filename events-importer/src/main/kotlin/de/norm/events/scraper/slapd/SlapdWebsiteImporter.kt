package de.norm.events.scraper.slapd

import de.norm.events.scraper.AcceptedLimitation
import de.norm.events.scraper.EventImporter
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.ImportResult
import de.norm.events.scraper.LimitedAspect
import de.norm.events.scraper.LogFields
import de.norm.events.scraper.VenueLimitations
import de.norm.events.scraper.resolveUrl
import io.github.oshai.kotlinlogging.KotlinLogging
import io.github.oshai.kotlinlogging.Level
import org.springframework.stereotype.Component

/**
 * Website importer for Slap'd, a Canva site whose programme is a Canva Code embed on the venue's own host.
 *
 * The homepage renders in the browser, but its boot data names the embed as
 * `_assets/remote/embed/codelet/<id>/index.html`. The source URL is the homepage, and each run reads the embed path from it, so a
 * republished embed with a new id is followed. The embed answers 404 to any request that is not an iframe load and redirects
 * one to `canvacode.com` with a signed path ([HtmlFetcher.fetchFrame]). A homepage without the path fails the run.
 *
 * The embed shows the current month alone, so the stale cleanup stays at the scrape's last date: the days left in a month
 * vanish when the venue swaps in the next one. Neither page sends validators.
 *
 * @see SlapdCalendarScraper for the parsing.
 * @see <a href="https://slapd.de/">Slap'd</a>
 */
@Component
class SlapdWebsiteImporter(
    private val htmlFetcher: HtmlFetcher
) : EventImporter {
    private val logger = KotlinLogging.logger {}
    private val scraper = SlapdCalendarScraper()

    override val eventSource: EventSource = EventSource.SLAPD
    override val fetchesBeyondEntryPage: Boolean = true

    override suspend fun importEvents(
        url: String,
        etag: String?,
        lastModified: String?
    ): ImportResult {
        val path = EMBED_PATH.find(htmlFetcher.fetchHtml(url))?.value
        checkNotNull(path) { "No calendar embed on the Slap'd homepage $url" }
        val embedUrl = resolveUrl(url, path)
        logger.at(Level.INFO) {
            message = "Reading the Slap'd calendar embed the homepage names"
            payload = mapOf(LogFields.URL to embedUrl)
        }
        val events = scraper.scrape(htmlFetcher.fetchFrame(embedUrl), url)
        return ImportResult.Success(events = events, etag = null, lastModified = null)
    }

    private companion object {
        val EMBED_PATH = Regex("""_assets/remote/embed/codelet/[a-z0-9]+/index\.html""")
    }
}

val SLAPD_LIMITATIONS =
    VenueLimitations(
        EventSource.SLAPD,
        AcceptedLimitation(LimitedAspect.IMAGE, "the calendar has no picture per event", verified = "2026-12-29"),
        AcceptedLimitation(LimitedAspect.TICKET_URL, "tickets and RSVPs go through one link list for the whole calendar", verified = "2026-12-29"),
        AcceptedLimitation(LimitedAspect.ARTISTS, "the acts and DJs appear only in each night's one line of prose", verified = "2026-12-29"),
        AcceptedLimitation(LimitedAspect.PROMOTERS, "the calendar names no promoter", verified = "2026-12-29")
    )
