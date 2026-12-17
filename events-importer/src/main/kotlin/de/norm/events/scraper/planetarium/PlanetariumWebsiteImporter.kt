package de.norm.events.scraper.planetarium

import de.norm.events.scraper.AcceptedLimitation
import de.norm.events.scraper.ApiClient
import de.norm.events.scraper.EventImporter
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.ImportResult
import de.norm.events.scraper.LimitedAspect
import de.norm.events.scraper.ScrapedField
import de.norm.events.scraper.SecondLanguagePage
import de.norm.events.scraper.VenueLimitations
import de.norm.events.scraper.enrichFromSharedPages
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.stereotype.Component
import java.net.URI

/**
 * Shared importer for the houses of the Stiftung Planetarium Berlin. The `/tickets` page is a Vue app that reads two
 * Drupal views as JSON: `/rest_event_dates`, every performance at every house for about six months ahead, and `/rest_event_pages`,
 * each production's categories, rooms and page ([PlanetariumApiScraper]). Each house is a **separate bean and
 * [EventSource]**, as the BigFeeling halls are, because a row has one venue: each reads both views and keeps its own dates.
 *
 * Every date of a production links one page, read once per run ([PlanetariumEventPageScraper]): the text, the header image
 * and the `Live` label that makes a music row a concert. Its English version, linked by `hreflang`, gives the second
 * language. A failed page flags its rows, and the upsert keeps what that page stored last time.
 *
 * @see <a href="https://www.planetarium.berlin/tickets">Termine &amp; Tickets</a>
 */
@Suppress("AbstractClassCanBeConcreteClass") // A base for the house importers below it; an instance of it alone names no venue.
abstract class AbstractPlanetariumImporter(
    private val apiClient: ApiClient,
    private val htmlFetcher: HtmlFetcher,
    private val site: PlanetariumSite
) : EventImporter {
    private val logger = KotlinLogging.logger(javaClass.name)
    private val scraper = PlanetariumApiScraper()
    private val pageScraper = PlanetariumEventPageScraper()

    override val eventSource: EventSource get() = site.eventSource
    override val listsWholeProgramme: Boolean = true
    override val fetchesBeyondEntryPage: Boolean = true

    override suspend fun importEvents(
        url: String,
        etag: String?,
        lastModified: String?
    ): ImportResult {
        val dates = apiClient.fetchJson(URI(url).resolve(DATES_PATH).toString())
        val pages = apiClient.fetchJson(URI(url).resolve(PAGES_PATH).toString())
        val listings = scraper.scrape(dates, pages, url, site)
        val music = listings.filter { it.music }.mapTo(mutableSetOf()) { it.event.sourceId }
        val events =
            enrichFromSharedPages(
                htmlFetcher::fetchDocument,
                listings.map { it.event },
                pageScraper::parse,
                { page, event -> pageScraper.apply(page, event, event.sourceId in music) },
                pageOwns = setOf(ScrapedField.DESCRIPTION, ScrapedField.IMAGE, ScrapedField.EVENT_TYPE),
                secondLanguage = SecondLanguagePage("en", pageScraper::description)
            )
        logger.info { "Scraped ${events.size} event(s) from ${site.name}" }
        return ImportResult.Success(events = events, etag = null, lastModified = null)
    }

    private companion object {
        const val DATES_PATH = "/rest_event_dates?_format=json"
        const val PAGES_PATH = "/rest_event_pages?_format=json"
    }
}

/** The Zeiss-Großplanetarium on Prenzlauer Allee: music shows, concerts, audio plays, talks and children's shows. */
@Component
class ZeissGrossplanetariumWebsiteImporter(
    apiClient: ApiClient,
    htmlFetcher: HtmlFetcher
) : AbstractPlanetariumImporter(apiClient, htmlFetcher, PlanetariumSite.ZEISS_GROSSPLANETARIUM)

/** The Archenhold-Sternwarte in Treptower Park: talks, science slams and children's dome shows. */
@Component
class ArchenholdSternwarteWebsiteImporter(
    apiClient: ApiClient,
    htmlFetcher: HtmlFetcher
) : AbstractPlanetariumImporter(apiClient, htmlFetcher, PlanetariumSite.ARCHENHOLD_STERNWARTE)

/** The Wilhelm-Foerster-Sternwarte on the Insulaner: its observing nights are out of scope, so a talk or a show is rare. */
@Component
class WilhelmFoersterSternwarteWebsiteImporter(
    apiClient: ApiClient,
    htmlFetcher: HtmlFetcher
) : AbstractPlanetariumImporter(apiClient, htmlFetcher, PlanetariumSite.WILHELM_FOERSTER_STERNWARTE)

/** The Planetarium am Insulaner, whose dates the feed places at the hill's shared location in its `Planetariumssaal`. */
@Component
class PlanetariumAmInsulanerWebsiteImporter(
    apiClient: ApiClient,
    htmlFetcher: HtmlFetcher
) : AbstractPlanetariumImporter(apiClient, htmlFetcher, PlanetariumSite.PLANETARIUM_AM_INSULANER)

/** The Helleum II in Kaulsdorf, a youth research centre whose workshops are out of scope. */
@Component
class HelleumIiWebsiteImporter(
    apiClient: ApiClient,
    htmlFetcher: HtmlFetcher
) : AbstractPlanetariumImporter(apiClient, htmlFetcher, PlanetariumSite.HELLEUM_II)

val PLANETARIUM_LIMITATIONS =
    VenueLimitations(
        sources =
            setOf(
                EventSource.ZEISS_GROSSPLANETARIUM,
                EventSource.ARCHENHOLD_STERNWARTE,
                EventSource.WILHELM_FOERSTER_STERNWARTE,
                EventSource.PLANETARIUM_AM_INSULANER,
                EventSource.HELLEUM_II
            ),
        limitations =
            listOf(
                AcceptedLimitation(LimitedAspect.PRICE, "the feed and the pages print no price; only the ticket shop shows one", verified = "2026-12-17"),
                AcceptedLimitation(LimitedAspect.DOORS_TIME, "the feed gives one start time per performance", verified = "2026-12-17"),
                AcceptedLimitation(LimitedAspect.GENRE, "the categories name formats, not music styles", verified = "2026-12-17"),
                AcceptedLimitation(
                    LimitedAspect.ARTISTS,
                    "the feed names no performer; a live act is named only in the title or the prose",
                    verified = "2026-12-17"
                ),
                AcceptedLimitation(LimitedAspect.PROMOTERS, "the feed names no organiser; the Stiftung presents every show", verified = "2026-12-17")
            )
    )
