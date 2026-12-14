package de.norm.events.scraper.lindenpark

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
 * Website importer for the Lindenpark in Potsdam, a WordPress site on Modern Events Calendar.
 *
 * `/veranstaltungen/` lists the whole programme, about fifty nights a year ahead, with the day, the title and
 * the room ([LindenparkListingPageScraper]). Each night's own page adds the clocks, prices, categories,
 * promoter and text ([LindenparkEventPageScraper]), so the run costs one GET per night. A failed page flags
 * the row, and the upsert keeps what that page stored last time.
 *
 * Not read: the homepage's JSON-LD holds only the `Highlight` slider, and its clocks are late by the UTC
 * offset. The plugin's iCalendar feed is switched off, and the REST collection `mec-events` has no dates.
 *
 * @see <a href="https://lindenpark.de/veranstaltungen/">Lindenpark Veranstaltungen</a>
 */
@Component
class LindenparkWebsiteImporter(
    htmlFetcher: HtmlFetcher
) : AbstractSinglePageWebsiteImporter(htmlFetcher, "Lindenpark", LindenparkListingPageScraper()::scrape) {
    override val eventSource: EventSource = EventSource.LINDENPARK
    override val listsWholeProgramme: Boolean = true

    private val eventPageScraper = LindenparkEventPageScraper()

    override val eventPageReader = EventPageReader(eventPageScraper::read, ::inScope)

    override val eventPageOwns: Set<ScrapedField> = setOf(ScrapedField.EVENT_TYPE, ScrapedField.START_TIME, ScrapedField.PRICES)
}

private val logger = KotlinLogging.logger {}

/** The page's row, or null when its page puts it out of scope. */
internal fun inScope(
    listed: ScrapedEvent,
    page: LindenparkEventPage
): ScrapedEvent? {
    val reason = page.outOfScope ?: return page.event
    logger.info { "Dropping Lindenpark entry '${listed.title}' (${listed.sourceId}): $reason" }
    return null
}

val LINDENPARK_LIMITATIONS =
    VenueLimitations(
        EventSource.LINDENPARK,
        AcceptedLimitation(LimitedAspect.GENRE, "the categories name formats, not styles", verified = "2026-12-13"),
        AcceptedLimitation(LimitedAspect.END_TIME, "the event pages print a start and a doors time, never an end", verified = "2026-12-13"),
        AcceptedLimitation(
            LimitedAspect.PROMOTERS,
            "most pages have no `Veranstalter` box, and a house night names `Lindenpark Potsdam` there",
            verified = "2026-12-14"
        )
    )
