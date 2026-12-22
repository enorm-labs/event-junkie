package de.norm.events.scraper.spindlerklatt

import de.norm.events.scraper.AbstractSinglePageWebsiteImporter
import de.norm.events.scraper.AcceptedLimitation
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.LimitedAspect
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.ScrapedField
import de.norm.events.scraper.VenueLimitations
import de.norm.events.scraper.isDitixEventPage
import de.norm.events.scraper.readDitixEventPage
import org.jsoup.nodes.Document
import org.springframework.stereotype.Component

/**
 * Website importer for Spindler & Klatt. The club page `/club` lists the whole programme as
 * static cards in plain HTML ([SpindlerKlattOverviewPageScraper]). The flyers stay on Wix's
 * media host.
 *
 * The site has no page per night, and the club holds one night a date, so the date is the
 * night's identity. The `/en/club` page repeats the same German titles.
 *
 * A card that links its night on a ditix ticket shop gets that page read ([readDitixEventPage]):
 * the text, the end, the presale price and the styles. A night the page credits to the Ü30 Party
 * Berlin series credits that series as promoter, not the company that runs the shop. Any other
 * night credits the stored promoter whose site the page links. A card with another link, as New
 * Year's Eve's, keeps the club page and is not fetched.
 *
 * @see <a href="https://www.spindlerklatt.com/club">Spindler & Klatt club programme</a>
 */
@Component
class SpindlerKlattWebsiteImporter(
    htmlFetcher: HtmlFetcher
) : AbstractSinglePageWebsiteImporter(htmlFetcher, "the Spindler & Klatt club page", SpindlerKlattOverviewPageScraper()::scrape) {
    override val eventSource: EventSource = EventSource.SPINDLER_KLATT
    override val listsWholeProgramme: Boolean = true

    override val enrichFromEventPage: (ScrapedEvent, Document) -> ScrapedEvent? = ::withDitixPage

    override fun hasEventPage(event: ScrapedEvent): Boolean = isDitixEventPage(event.sourceUrl)

    override val eventPageOwns: Set<ScrapedField> = setOf(ScrapedField.DESCRIPTION, ScrapedField.GENRE, ScrapedField.PRICES, ScrapedField.RUN_DATES)
}

/** [listed] with what its ditix page adds; the card's own date, start and title stay. */
internal fun withDitixPage(
    listed: ScrapedEvent,
    document: Document
): ScrapedEvent? {
    val page = readDitixEventPage(document) ?: return null
    val end = page.end?.takeIf { it.toLocalDate() >= listed.eventDate }
    val series = UE30_SERIES.takeIf { name -> listOfNotNull(listed.title, page.name, page.description).any { it.contains(name, ignoreCase = true) } }
    return listed.copy(
        description = page.description ?: listed.description,
        endDate = end?.toLocalDate() ?: listed.endDate,
        endTime = end?.toLocalTime() ?: listed.endTime,
        pricePresale = page.pricePresale ?: listed.pricePresale,
        genre = page.genre ?: listed.genre,
        promoters = listOfNotNull(series),
        promoterWebsites = if (series != null && page.website != null) mapOf(series to page.website) else emptyMap(),
        promoterLinks = if (series == null) listOfNotNull(page.website) else emptyList()
    )
}

/** The party series that holds most of the club's nights, as its pages name it. */
private const val UE30_SERIES = "Ü30 Party Berlin"

val SPINDLER_KLATT_LIMITATIONS =
    VenueLimitations(
        EventSource.SPINDLER_KLATT,
        AcceptedLimitation(LimitedAspect.SUBTITLE, "each night has a date line and a title, no second title line", verified = "2026-11-12"),
        AcceptedLimitation(LimitedAspect.DESCRIPTION, "a night without a ditix ticket page has no text; the club page prints none", verified = "2026-12-22"),
        AcceptedLimitation(LimitedAspect.EVENT_TYPE, "the site names no category; every night is a themed party", verified = "2026-11-12"),
        AcceptedLimitation(LimitedAspect.DOORS_TIME, "the site prints one start time per night", verified = "2026-11-12"),
        AcceptedLimitation(
            LimitedAspect.END_TIME,
            "a night without a ditix ticket page has an end time only when it is an early night",
            verified = "2026-12-22"
        ),
        AcceptedLimitation(LimitedAspect.GENRE, "a night without a ditix ticket page names no style", verified = "2026-12-22"),
        AcceptedLimitation(
            LimitedAspect.PRICE,
            "a night without a ditix ticket page has no price; a ditix page prints the presale price, not the box office's",
            verified = "2026-12-22"
        ),
        AcceptedLimitation(LimitedAspect.ARTISTS, "the site publishes no line-ups", verified = "2026-11-12"),
        AcceptedLimitation(
            LimitedAspect.PROMOTERS,
            "only a ditix ticket page names a promoter: the Ü30 Party Berlin series, or the site it links",
            verified = "2026-12-22"
        ),
        AcceptedLimitation(LimitedAspect.SOLD_OUT, "the site states no ticket status", verified = "2026-11-12"),
        AcceptedLimitation(LimitedAspect.CANCELLATION, "the site has no status field, so a cancelled night can only disappear", verified = "2026-11-12"),
        AcceptedLimitation(
            LimitedAspect.PER_EVENT_PAGE,
            "the site publishes no page per night; a night with a ditix ticket page points at that page, every other at the club page",
            verified = "2026-12-22"
        )
    )
