package de.norm.events.scraper.orangerieoranienburg

import de.norm.events.scraper.AbstractFanOutImporter
import de.norm.events.scraper.AcceptedLimitation
import de.norm.events.scraper.ApiClient
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.LimitedAspect
import de.norm.events.scraper.SCRAPER_JSON
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.VenueLimitations
import de.norm.events.scraper.stringOrNull
import org.springframework.stereotype.Component
import java.net.URI

/**
 * Website importer for the Orangerie Oranienburg, whose programme sits in the town's WordPress event calendar on
 * oranienburg-erleben.de. The `/orangerie/` page shows ten events in a carousel and drops the rest, and the REST
 * `event` type carries no date. So the run asks the REST API for the location terms that name the Orangerie in
 * Oranienburg or the Schlosspark (editors spell it four ways), lists their events, and reads each event's page
 * ([OrangerieOranienburgEventPageScraper]). The REST list holds only events still to come.
 *
 * @see <a href="https://www.oranienburg-erleben.de/orangerie/">Orangerie Oranienburg</a>
 */
@Component
class OrangerieOranienburgWebsiteImporter(
    private val apiClient: ApiClient,
    private val htmlFetcher: HtmlFetcher
) : AbstractFanOutImporter<String>() {
    override val eventSource: EventSource = EventSource.ORANGERIE_ORANIENBURG
    override val listsWholeProgramme: Boolean = true
    override val noInputReadMessage: String = "No Orangerie Oranienburg event page could be read"

    private val pageScraper = OrangerieOranienburgEventPageScraper()

    override suspend fun inputs(url: String): List<String> {
        val api = URI(url).resolve("/wp-json/wp/v2/").toString()
        val terms =
            SCRAPER_JSON
                .readTree(apiClient.fetchJson("${api}event-location-name?search=orangerie&per_page=100&_fields=id,name"))
                .filter { isOrangerieOranienburg(it.stringOrNull("name")) }
                .map { it.path("id").asLong() }
        check(terms.isNotEmpty()) { "No Orangerie Oranienburg location term at $api" }
        return SCRAPER_JSON
            .readTree(apiClient.fetchJson("${api}event?event-location-name=${terms.joinToString(",")}&per_page=100&_fields=link"))
            .mapNotNull { it.stringOrNull("link") }
            .distinct()
    }

    override suspend fun read(input: String): List<ScrapedEvent> = listOfNotNull(pageScraper.scrape(htmlFetcher.fetchDocument(input), input))

    override fun failure(input: String): String = "Failed to read Orangerie Oranienburg event page $input, skipping"

    override fun doneLine(
        events: Int,
        inputs: Int
    ): String = "Scraped $events Orangerie Oranienburg event(s) from $inputs page(s)"

    companion object {
        private val ORANGERIE = Regex("""\bOrangerie\b""", RegexOption.IGNORE_CASE)
        private val PLACE = Regex("""Oranienburg|Schlosspark""", RegexOption.IGNORE_CASE)

        /** Whether a location term's [name] is this house: `Orangerie im Schlosspark Oranienburg`, `Orangerie Oranienburg`. */
        fun isOrangerieOranienburg(name: String?): Boolean = name != null && ORANGERIE.containsMatchIn(name) && PLACE.containsMatchIn(name)
    }
}

val ORANGERIE_ORANIENBURG_LIMITATIONS =
    VenueLimitations(
        EventSource.ORANGERIE_ORANIENBURG,
        AcceptedLimitation(
            LimitedAspect.ARTISTS,
            "a show bills the act its title names; a dinner, a revue or a concert names its performers only in prose",
            verified = "2026-12-18"
        ),
        AcceptedLimitation(LimitedAspect.GENRE, "the site files a night under a broad category and names no style", verified = "2026-12-17"),
        AcceptedLimitation(LimitedAspect.DOORS_TIME, "each event states its start and end, no doors time", verified = "2026-12-17"),
        AcceptedLimitation(
            LimitedAspect.PROMOTERS,
            "the contact field names the town's own culture company on the nights it presents, which is no promoter",
            verified = "2026-12-18"
        ),
        AcceptedLimitation(LimitedAspect.SOLD_OUT, "the ticket status sits in the outside ticket shop", verified = "2026-12-17"),
        AcceptedLimitation(LimitedAspect.CANCELLATION, "the site has no status field, so a cancelled event can only disappear", verified = "2026-12-17")
    )
