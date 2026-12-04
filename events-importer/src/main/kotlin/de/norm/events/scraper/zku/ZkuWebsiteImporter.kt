package de.norm.events.scraper.zku

import de.norm.events.scraper.AbstractSinglePageWebsiteImporter
import de.norm.events.scraper.AcceptedLimitation
import de.norm.events.scraper.EventPageReader
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.LimitedAspect
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.ScrapedField
import de.norm.events.scraper.VenueLimitations
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.stereotype.Component

/**
 * Website importer for ZK/U – Zentrum für Kunst und Urbanistik, a TYPO3 site with no feed. The
 * homepage calendar holds every dated entry from the start of the month on ([ZkuCalendarScraper]),
 * and each entry's `/timeline/<slug>/` page adds the blurb, line-up, host and entry line
 * ([ZkuEventPageScraper]).
 *
 * The programme is mostly not a stage: markets, workshops, open studios and conferences share the
 * calendar with the talks, screenings, concerts and club nights, so the calendar scraper drops
 * them by name. A page whose blurb opens with such a format drops its row too: `Creating Art with Natural
 * Materials` is "an afternoon workshop" only there (event 16678). The `/de/` pages are no second language: many fall back to the English text or
 * carry a `[Translate to Deutsch:]` placeholder.
 *
 * @see <a href="https://www.zku-berlin.org/">ZK/U homepage calendar</a>
 */
@Component
class ZkuWebsiteImporter(
    htmlFetcher: HtmlFetcher
) : AbstractSinglePageWebsiteImporter(htmlFetcher, "the ZK/U calendar", ZkuCalendarScraper()::scrape) {
    override val eventSource: EventSource = EventSource.ZKU

    private val eventPageScraper = ZkuEventPageScraper()

    override val eventPageReader = EventPageReader(eventPageScraper::enrich, ::unlessParticipation)

    /** The page has the full flyer and the line-up. The calendar has a crop and no acts. */
    override val eventPageOwns: Set<ScrapedField> = setOf(ScrapedField.IMAGE, ScrapedField.ARTISTS)
}

private val logger = KotlinLogging.logger {}

/**
 * The enriched row, or null when the blurb's first paragraph names a participation format the title and the
 * subtitle do not ([isZkuParticipationFormat]).
 */
internal fun unlessParticipation(
    listed: ScrapedEvent,
    enriched: ScrapedEvent
): ScrapedEvent? {
    val opening = enriched.description?.substringBefore("\n\n")
    if (opening == null || !isZkuParticipationFormat(listed.title, opening)) return enriched
    logger.info { "Dropping ZK/U entry '${listed.title}': its page opens with a participation format" }
    return null
}

val ZKU_LIMITATIONS =
    VenueLimitations(
        EventSource.ZKU,
        AcceptedLimitation(
            LimitedAspect.EVENT_TYPE,
            "the site names no category, so the type comes from the entry's own words and an untyped one stays other",
            verified = "2026-10-17"
        ),
        AcceptedLimitation(LimitedAspect.DOORS_TIME, "the site prints one time range per entry", verified = "2026-10-17"),
        AcceptedLimitation(LimitedAspect.GENRE, "the site names no style", verified = "2026-10-17"),
        AcceptedLimitation(LimitedAspect.SOLD_OUT, "the site states no ticket status", verified = "2026-10-17"),
        AcceptedLimitation(LimitedAspect.CANCELLATION, "the site has no status field, so a cancelled entry can only disappear", verified = "2026-10-17"),
        AcceptedLimitation(
            LimitedAspect.ARTISTS,
            "a concert page bills its acts in free prose blocks, so only a `Line up` list or the title names them",
            verified = "2026-10-17"
        ),
        AcceptedLimitation(
            LimitedAspect.PRICE,
            "most pages print no entry line, and a ticket button links an outside shop without a price",
            verified = "2026-10-19"
        ),
        AcceptedLimitation(LimitedAspect.PROMOTERS, "only some pages carry a `hosted by` credit", verified = "2026-10-19")
    )
