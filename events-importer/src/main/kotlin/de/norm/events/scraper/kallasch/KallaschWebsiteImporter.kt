package de.norm.events.scraper.kallasch

import de.norm.events.common.BERLIN
import de.norm.events.scraper.AbstractJsonApiImporter
import de.norm.events.scraper.AcceptedLimitation
import de.norm.events.scraper.ApiClient
import de.norm.events.scraper.DocumentFetch
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.LimitedAspect
import de.norm.events.scraper.ScrapedField
import de.norm.events.scraper.SharedPages
import de.norm.events.scraper.VenueLimitations
import de.norm.events.scraper.descriptionText
import org.springframework.stereotype.Component
import java.net.URI
import java.time.Clock

/**
 * Website importer for the Kallasch&, a WordPress site on Modern Events Calendar. The
 * `/programm/` listing renders six events and loads the rest by AJAX, so the importer reads the
 * plugin's iCalendar feed (`/?mec-ical-feed=1`) instead: every upcoming entry in one response,
 * with its category, description, poster and recurrence. The configured URL stays the listing,
 * the venue's real entry point; the feed is resolved against its host. No conditional request,
 * because the series horizon moves with the clock.
 *
 * The feed writes the end of a paragraph and of a line alike, so the description comes from the event page, read once
 * per series (event 22510). A page without a text keeps the feed's.
 *
 * @see KallaschCalendarScraper for the parsing.
 * @see <a href="https://kallasch.berlin/programm/">Kallasch& Programm</a>
 */
@Component
class KallaschWebsiteImporter(
    apiClient: ApiClient,
    htmlFetcher: HtmlFetcher,
    /** Clock anchoring the series horizon; override in tests. */
    clock: Clock = Clock.system(BERLIN)
) : AbstractJsonApiImporter(apiClient, "Kallasch&", { calendar, _ -> KallaschCalendarScraper(clock).scrape(calendar) }) {
    override val eventSource: EventSource = EventSource.KALLASCH

    override val sharedPages: Pair<DocumentFetch, SharedPages<*>> =
        htmlFetcher::fetchDocument to
            SharedPages(
                parse = { page -> page },
                apply = { page, event -> page.selectFirst(DESCRIPTION)?.descriptionText()?.let { event.copy(description = it) } ?: event },
                pageOwns = setOf(ScrapedField.DESCRIPTION),
                key = { it.sourceUrl.substringBefore('?') }
            )

    override fun requestUrl(url: String): String = URI(url).resolve(FEED_PATH).toString()

    private companion object {
        const val FEED_PATH = "/?mec-ical-feed=1"

        const val DESCRIPTION = ".mec-single-event-description"
    }
}

val KALLASCH_LIMITATIONS =
    VenueLimitations(
        EventSource.KALLASCH,
        AcceptedLimitation(LimitedAspect.GENRE, "the feed files a night by format only, never by style", verified = "2026-10-17"),
        AcceptedLimitation(LimitedAspect.PRICE, "most nights are free, and a price appears only in the prose", verified = "2026-10-17"),
        AcceptedLimitation(LimitedAspect.DOORS_TIME, "the feed carries one time per night", verified = "2026-10-17"),
        AcceptedLimitation(LimitedAspect.TICKET_URL, "the feed links no ticket shop", verified = "2026-10-17"),
        AcceptedLimitation(LimitedAspect.ARTISTS, "a series names only itself, and its guests appear only in the prose", verified = "2026-10-17"),
        AcceptedLimitation(LimitedAspect.PROMOTERS, "the bar programmes its own nights and names no promoter", verified = "2026-10-17"),
        AcceptedLimitation(LimitedAspect.SOLD_OUT, "the feed marks no night sold out", verified = "2026-10-17"),
        AcceptedLimitation(LimitedAspect.CANCELLATION, "a cancelled date leaves the feed instead of being marked", verified = "2026-10-17")
    )
