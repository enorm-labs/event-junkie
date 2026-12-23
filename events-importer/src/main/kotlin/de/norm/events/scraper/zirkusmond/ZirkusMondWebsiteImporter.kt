package de.norm.events.scraper.zirkusmond

import de.norm.events.scraper.AbstractFanOutImporter
import de.norm.events.scraper.AcceptedLimitation
import de.norm.events.scraper.ApiClient
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.LimitedAspect
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.VenueLimitations
import org.springframework.stereotype.Component
import java.net.URI

/**
 * Website importer for Zirkus Mond. The `/shows` page is rendered from the house's own JSON API, so the importer reads
 * the API: the configured URL is the list, `https://zirkusmond.de/api/shows/`, and each show is one more request
 * ([ZirkusMondApiScraper]). The API sends no validators. A show whose request fails is skipped, and the run is then
 * incomplete. The site books its own seats, so the show page is the ticket link unless a show names an outside shop.
 *
 * @see <a href="https://zirkusmond.de/shows">Zirkus Mond Shows</a>
 */
@Component
class ZirkusMondWebsiteImporter(
    private val apiClient: ApiClient
) : AbstractFanOutImporter<String>() {
    private val scraper = ZirkusMondApiScraper()

    override val eventSource: EventSource = EventSource.ZIRKUS_MOND
    override val listsWholeProgramme: Boolean = true
    override val noInputReadMessage: String = "No Zirkus Mond show could be read"

    override suspend fun inputs(url: String): List<String> = scraper.showIds(apiClient.fetchJson(url)).map { URI(url).resolve("$it").toString() }

    override suspend fun read(input: String): List<ScrapedEvent> = scraper.scrape(apiClient.fetchJson(input))

    override fun failure(input: String): String = "Failed to read Zirkus Mond show $input, skipping it"

    override fun doneLine(
        events: Int,
        inputs: Int
    ): String = "Scraped $events Zirkus Mond event(s) from $inputs show(s)"
}

val ZIRKUS_MOND_LIMITATIONS =
    VenueLimitations(
        EventSource.ZIRKUS_MOND,
        AcceptedLimitation(LimitedAspect.END_TIME, "the API states no end time; a run time is only in the text", verified = "2026-12-23"),
        AcceptedLimitation(LimitedAspect.PRICE_BOX_OFFICE, "a show names one price range, not a box-office price", verified = "2026-12-23"),
        AcceptedLimitation(LimitedAspect.ARTISTS, "a show credits its cast in a styled HTML poster, not as a list", verified = "2026-12-23"),
        AcceptedLimitation(LimitedAspect.EVENT_TYPE, "the API names no category, so every date is a show", verified = "2026-12-23"),
        AcceptedLimitation(LimitedAspect.GENRE, "the API names no genre", verified = "2026-12-23"),
        AcceptedLimitation(LimitedAspect.PROMOTERS, "a visiting company is named in the title, not as a promoter", verified = "2026-12-23")
    )
