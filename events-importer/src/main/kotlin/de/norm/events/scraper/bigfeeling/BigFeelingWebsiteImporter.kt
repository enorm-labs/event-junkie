package de.norm.events.scraper.bigfeeling

import de.norm.events.scraper.AbstractSinglePageWebsiteImporter
import de.norm.events.scraper.AcceptedLimitation
import de.norm.events.scraper.EventPageReader
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.LimitedAspect
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.VenueLimitations
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.stereotype.Component

/**
 * Shared importer for the three halls the BigFeeling agency runs in Bernau: [EventSource.STADTHALLE_AM_STEINTOR],
 * [EventSource.S_ARENA_BERNAU] and [EventSource.OFENHAUS_AM_GASWERK].
 *
 * `/de/veranstaltungen` on `bigfeeling-events.de` lists the whole programme of all three, about a year ahead, on one page
 * ([BigFeelingListingPageScraper]). Each hall is a **separate bean and [EventSource]**, as at Club der Visionäre, because a
 * row has one venue: each reads the same page and keeps its own hall's cards. Each card's link leads to the event's page on
 * the hall's own site (`arena-bernau.de`, `stadthalle-am-steintor.de`), which adds the doors time, price and text
 * ([BigFeelingEventPageScraper]). A failed page flags the row, and the upsert keeps what that page stored last time. A page
 * whose text bills a concert, symphony, state or chamber orchestra drops its row as a classical concert (EVENT_SCOPE.md §3.4).
 *
 * The page has no pager. The arena's own list holds no card that the page lacks, so the one page is the whole programme.
 *
 * @see <a href="https://www.bigfeeling-events.de/de/veranstaltungen">BigFeeling Veranstaltungen</a>
 */
@Suppress("AbstractClassCanBeConcreteClass") // A base for the hall importers below it; an instance of it alone names no venue.
abstract class AbstractBigFeelingVenueImporter(
    htmlFetcher: HtmlFetcher,
    private val venue: BigFeelingVenue
) : AbstractSinglePageWebsiteImporter(
        htmlFetcher,
        venue.eventSource.name,
        BigFeelingListingPageScraper().let { scraper -> { document, url -> scraper.scrape(document, url, venue) } }
    ) {
    override val eventSource: EventSource get() = venue.eventSource
    override val listsWholeProgramme: Boolean = true

    private val eventPageScraper = BigFeelingEventPageScraper()

    override val eventPageReader = EventPageReader(eventPageScraper::enrich, ::inScope)
}

private val logger = KotlinLogging.logger {}

/** The page's row, or null when its text bills an orchestra (EVENT_SCOPE.md §3.4). */
private fun inScope(
    listed: ScrapedEvent,
    page: ScrapedEvent
): ScrapedEvent? {
    if (!billsAnOrchestra(page.description)) return page
    logger.info { "Dropping BigFeeling entry '${listed.title}' (${listed.sourceId}): a classical concert" }
    return null
}

/** The Stadthalle am Steintor: concerts, shows, comedy and parties. */
@Component
class StadthalleAmSteintorWebsiteImporter(
    htmlFetcher: HtmlFetcher
) : AbstractBigFeelingVenueImporter(htmlFetcher, BigFeelingVenue.STADTHALLE)

/** The S Arena, Bernau's basketball hall, which also hosts concerts, club nights and shows. */
@Component
class SArenaBernauWebsiteImporter(
    htmlFetcher: HtmlFetcher
) : AbstractBigFeelingVenueImporter(htmlFetcher, BigFeelingVenue.S_ARENA)

/** The Ofenhaus am Gaswerk, a hall at the old gasworks, for a few concerts a year. */
@Component
class OfenhausAmGaswerkWebsiteImporter(
    htmlFetcher: HtmlFetcher
) : AbstractBigFeelingVenueImporter(htmlFetcher, BigFeelingVenue.OFENHAUS)

val BIGFEELING_LIMITATIONS =
    VenueLimitations(
        sources = setOf(EventSource.STADTHALLE_AM_STEINTOR, EventSource.S_ARENA_BERNAU, EventSource.OFENHAUS_AM_GASWERK),
        limitations =
            listOf(
                AcceptedLimitation(LimitedAspect.GENRE, "the categories name formats, not styles", verified = "2026-12-13"),
                AcceptedLimitation(LimitedAspect.END_TIME, "the pages print a start and a doors time, never an end", verified = "2026-12-13"),
                AcceptedLimitation(LimitedAspect.PRICE_BOX_OFFICE, "the pages print one price, the cheapest tier", verified = "2026-12-13"),
                AcceptedLimitation(
                    LimitedAspect.PRICE,
                    "a night sold by an outside shop prints no price, only a `Tickets & Infos (extern)` link",
                    verified = "2026-12-14"
                ),
                AcceptedLimitation(
                    LimitedAspect.PROMOTERS,
                    "the pages name no organiser, but for a rare line in the text (`als Hauptveranstalter`)",
                    verified = "2026-12-14"
                ),
                AcceptedLimitation(
                    LimitedAspect.EVENT_TYPE,
                    "only the `Konzerte` and `Comedy` categories name a type; a night in another category is typed from its title",
                    verified = "2026-12-29"
                )
            )
    )
