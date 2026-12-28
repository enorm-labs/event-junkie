package de.norm.events.scraper.pastiche

import de.norm.events.scraper.AbstractSinglePageWebsiteImporter
import de.norm.events.scraper.AcceptedLimitation
import de.norm.events.scraper.EventImporter
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.HttpFetchException
import de.norm.events.scraper.ImportResult
import de.norm.events.scraper.LimitedAspect
import de.norm.events.scraper.LogFields
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.ScrapedField
import de.norm.events.scraper.VenueLimitations
import io.github.oshai.kotlinlogging.KotlinLogging
import io.github.oshai.kotlinlogging.Level
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.springframework.stereotype.Component
import java.net.URI

private val logger = KotlinLogging.logger {}

/**
 * Website importer for Pastiche, a Cargo site with no API: the homepage, the programme page it links, then each event's own page.
 *
 * The venue names the programme page after the month (`/programme-december`) and leaves the old one stale or dead, so the
 * source URL is the homepage. Each run takes the homepage's first `/programme` or `/programme-<slug>` link that does not
 * answer 404 or 410 (#5904). An in-page `#programme-<slug>` link counts as `/programme-<slug>`. A homepage with no such
 * link fails the run with the homepage named.
 *
 * The programme page lists the current month in server-rendered HTML, without a year
 * ([PasticheProgrammePageScraper]). Each event's page adds the poster and the full text
 * ([PasticheEventPageScraper]). A row without a button keeps the programme page as its link and is not
 * read again. The page shows one month, so the stale cleanup stays at the scrape's last date.
 *
 * @see <a href="https://pasticheinternational.com/">Pastiche</a>
 */
@Component
class PasticheWebsiteImporter(
    private val htmlFetcher: HtmlFetcher
) : EventImporter {
    private val programme = ProgrammeImporter(htmlFetcher)

    override val eventSource: EventSource = EventSource.PASTICHE
    override val fetchesBeyondEntryPage: Boolean = true

    override suspend fun importEvents(
        url: String,
        etag: String?,
        lastModified: String?
    ): ImportResult {
        val links = programmeLinks(htmlFetcher.fetchDocument(url), url)
        check(links.isNotEmpty()) { "No programme link on the Pastiche homepage $url" }
        for (link in links) {
            try {
                return programme.importEvents(link, etag, lastModified).also {
                    logger.at(Level.INFO) {
                        message = "Read the Pastiche programme the homepage links"
                        payload = mapOf(LogFields.URL to link)
                    }
                }
            } catch (e: HttpFetchException) {
                if (e.statusCode !in DEAD) throw e
                logger.at(Level.WARN) {
                    message = "The Pastiche homepage links a dead programme page, trying the next"
                    cause = e
                    payload = mapOf(LogFields.URL to link, LogFields.HTTP_STATUS to e.statusCode)
                }
            }
        }
        error("No programme link on the Pastiche homepage $url answers: ${links.joinToString()}")
    }

    /** One month's programme page; an event page's failure is flagged there, so a [HttpFetchException] out of it is the page's own. */
    private class ProgrammeImporter(
        htmlFetcher: HtmlFetcher
    ) : AbstractSinglePageWebsiteImporter(htmlFetcher, "the Pastiche programme", PasticheProgrammePageScraper()::scrape) {
        override val eventSource: EventSource = EventSource.PASTICHE
        override val enrichFromEventPage: (ScrapedEvent, Document) -> ScrapedEvent? = PasticheEventPageScraper()::enrich
        override val eventPageOwns: Set<ScrapedField> = setOf(ScrapedField.DESCRIPTION, ScrapedField.IMAGE, ScrapedField.START_TIME)

        override fun hasEventPage(event: ScrapedEvent): Boolean = !PROGRAMME_PAGE.containsMatchIn(event.sourceUrl)
    }

    private companion object {
        val PROGRAMME_PAGE = Regex("""/programme(?:-[a-z0-9]+)?/?$""")
        val DEAD = setOf(404, 410)

        /**
         * The [homepage]'s links to a programme page on its own host, in page order, each once. Cargo links an
         * image through a `media-item`, so any element with an `href` counts. Cargo also links a page in place, by
         * a fragment: `#programme-january` opens `/programme-january`.
         */
        fun programmeLinks(
            homepage: Document,
            url: String
        ): List<String> {
            val host = URI(url).host
            return homepage
                .select("[href]")
                .map { pageUrl(it, url).substringBefore('#').substringBefore('?') }
                .filter { PROGRAMME_PAGE.containsMatchIn(it) && runCatching { URI(it).host }.getOrNull() == host }
                .distinct()
        }

        private fun pageUrl(
            link: Element,
            url: String
        ): String {
            val href = link.attr("href")
            if (!href.startsWith('#')) return link.absUrl("href")
            return runCatching { URI(url).resolve("/" + href.drop(1)).toString() }.getOrDefault("")
        }
    }
}

val PASTICHE_LIMITATIONS =
    VenueLimitations(
        EventSource.PASTICHE,
        AcceptedLimitation(LimitedAspect.PAGINATION, "the programme page shows the current month only", verified = "2026-10-18"),
        AcceptedLimitation(
            LimitedAspect.EVENT_TYPE,
            "the venue names a format only on some nights, so a night without one is read as a concert",
            verified = "2026-10-18"
        ),
        AcceptedLimitation(LimitedAspect.ARTISTS, "the site has no line-up field, so only a night billed as live or DJ names its act", verified = "2026-10-18"),
        AcceptedLimitation(LimitedAspect.GENRE, "the site names no style per night", verified = "2026-10-27"),
        AcceptedLimitation(LimitedAspect.DOORS_TIME, "each event states its start and end, no doors time", verified = "2026-10-18"),
        AcceptedLimitation(
            LimitedAspect.PRICE,
            "the price sits in a shop widget the page renders with JavaScript; a free-entry phrase in the page body is read",
            verified = "2026-10-18"
        ),
        AcceptedLimitation(
            LimitedAspect.SOLD_OUT,
            "the ticket status sits in the same shop widget; only a programme button that reads SOLD OUT is read",
            verified = "2026-12-10"
        ),
        AcceptedLimitation(LimitedAspect.CANCELLATION, "the site has no status field, so a cancelled event can only disappear", verified = "2026-10-18"),
        AcceptedLimitation(LimitedAspect.PROMOTERS, "the venue presents every night itself", verified = "2026-10-18")
    )
