package de.norm.events.scraper.so36

import de.norm.events.scraper.AbstractTwoPageWebsiteImporter
import de.norm.events.scraper.AcceptedLimitation
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.ImportResult
import de.norm.events.scraper.LimitedAspect
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.ScrapedField
import de.norm.events.scraper.VenueLimitations
import de.norm.events.scraper.withChildrensShowsMarked
import org.springframework.stereotype.Component

/**
 * Website importer for SO36 Berlin's Ticket-Toaster shop platform.
 *
 * 1. [HtmlFetcher] fetches `/tickets` conditionally (ETag / Last-Modified). The configured
 * source URL points straight at `/tickets` (the homepage 302-redirects there) to save the hop,
 * though the scraper client now follows redirects either way.
 * 2. [So36OverviewPageScraper] discovers every event and its detail URL (plus fallback title and date).
 * 3. Each `/produkte/…` detail page via [HtmlFetcher].
 * 4. [So36DetailPageScraper] — primary for type, subtitle, times, description, image, price,
 * free admission, ticket link, promoter and status.
 * 5. A detail page whose JSON-LD places the night at another house, or whose title bills a market, drops its event
 * ([So36DetailPageScraper.isOutOfScope], #5702, #5874).
 * 6. The shop sells one festival as several products. [withFestivalPassesMerged] keeps one event for them.
 *
 * @see So36OverviewPageScraper for overview parsing (discovery, fallback data).
 * @see So36DetailPageScraper for detail parsing (the primary per-event source).
 * @see <a href="https://www.so36.com/tickets">SO36 program</a>
 */
@Component
class So36WebsiteImporter(
    htmlFetcher: HtmlFetcher
) : AbstractTwoPageWebsiteImporter(
        htmlFetcher,
        So36OverviewPageScraper()::scrape,
        So36DetailPageScraper()::scrape,
        So36DetailPageScraper()::isOutOfScope
    ) {
    /** Only the event page types a night, so a failed page keeps the stored type (#2505). */
    override val detailPageOwns: Set<ScrapedField> = setOf(ScrapedField.IMAGE, ScrapedField.EVENT_TYPE)

    override val eventSource: EventSource = EventSource.SO36
    override val listsWholeProgramme: Boolean = true

    /**
     * Marks a children's show `for-children` once the detail page has merged in: only its subtitle says so
     * (`ROLLER KIDZ`, `Rollschuhdisko für Kinder`), so neither page alone can tell (#3796).
     */
    override suspend fun importEvents(
        url: String,
        etag: String?,
        lastModified: String?
    ): ImportResult = super.importEvents(url, etag, lastModified).withChildrensShowsMarked().withFestivalPassesMerged()
}

private val FESTIVAL_PASS = Regex("""\s+-\s+FESTIVALTICKET$""", RegexOption.IGNORE_CASE)
private val WEEKEND_PASS = Regex("""\s+-\s+WEEKENDTICKET$""", RegexOption.IGNORE_CASE)

/**
 * The festival once, under its own name: `GROSSSTADTWAHNSINN 2027 - FESTIVALTICKET` loses its suffix, and the
 * `- WEEKENDTICKET` for two of its three days goes (events 20223 and 20224). A weekend pass without a festival
 * pass beside it stays, because it is then the only row of its festival.
 */
private fun ImportResult.withFestivalPassesMerged(): ImportResult {
    if (this !is ImportResult.Success) return this
    val festivals = events.map(ScrapedEvent::title).filter(FESTIVAL_PASS::containsMatchIn).map { it.replace(FESTIVAL_PASS, "") }
    return copy(
        events =
            events
                .filterNot { WEEKEND_PASS.containsMatchIn(it.title) && it.title.replace(WEEKEND_PASS, "") in festivals }
                .map { it.copy(title = it.title.replace(FESTIVAL_PASS, "")) }
    )
}

val SO36_LIMITATIONS =
    VenueLimitations(
        EventSource.SO36,
        AcceptedLimitation(
            LimitedAspect.PRICE,
            "the shop exposes prices only as ticket categories, so a door-only event without an Abendkasse category carries no figure",
            verified = "2026-09-30"
        ),
        AcceptedLimitation(
            LimitedAspect.SOLD_OUT,
            "the JSON-LD offer reports `SoldOut` for the external shops most events sell through, even when those shops still have tickets, so it is not read",
            verified = "2026-08-25"
        ),
        AcceptedLimitation(LimitedAspect.GENRE, "the shop tags each event only as Konzert, Party or Event, never a genre", verified = "2026-09-30")
    )
