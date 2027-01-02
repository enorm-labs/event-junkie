package de.norm.events.scraper.speiches

import de.norm.events.common.BERLIN
import de.norm.events.event.EventType
import de.norm.events.scraper.AbstractSinglePageWebsiteImporter
import de.norm.events.scraper.AcceptedLimitation
import de.norm.events.scraper.EventPageReader
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.LimitedAspect
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.VenueLimitations
import de.norm.events.scraper.parseGermanDate
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.LocalDate

/**
 * Website importer for Speiches Rock- und Blueskneipe, whose programme is a table on rockradio.de,
 * the internet radio that broadcasts from the pub. The pub's own site shows it in an iframe.
 *
 * One page lists every booked night, about three months ahead. Each night has a page on rockradio.de, but it
 * repeats the row and adds only the anniversary motto and the year. Only a row dated 1 January needs that year:
 * acts without a date stand there as placeholders, stored years ahead. The scraper skips such a row until 31 days before
 * the day. From then on its page is fetched, and a row whose page names another date is dropped (#7972). When that page fails, the row stays.
 *
 * Accepted: in the December before the year its page prints, a placeholder reads as a real night, because nothing on the page differs (#7994).
 *
 * @see SpeichesOverviewPageScraper for the parsing.
 */
@Component
class SpeichesWebsiteImporter(
    htmlFetcher: HtmlFetcher,
    /** Clock for the scraper's year inference; override in tests. */
    clock: Clock = Clock.system(BERLIN)
) : AbstractSinglePageWebsiteImporter(htmlFetcher, "Speiche", SpeichesOverviewPageScraper(clock)::scrape) {
    override val eventSource: EventSource = EventSource.SPEICHES
    override val listsWholeProgramme: Boolean = true

    private val logger = KotlinLogging.logger {}

    override val eventPageReader = EventPageReader(parse = { _, page -> printedDate(page) }, resolve = ::unlessPlaceholder)

    override fun hasEventPage(event: ScrapedEvent): Boolean = event.eventDate.isPlaceholderDay()

    private fun printedDate(page: Document): LocalDate? = parseGermanDate(FULL_DATE.find(page.text())?.value)

    private fun unlessPlaceholder(
        event: ScrapedEvent,
        printed: LocalDate
    ): ScrapedEvent? {
        if (printed == event.eventDate) return event
        logger.debug { "Skipping Speiche placeholder ${event.sourceId}: its page prints $printed, the row reads as ${event.eventDate}" }
        return null
    }

    private companion object {
        val FULL_DATE = Regex("""\b\d{2}\.\d{2}\.\d{4}\b""")
    }
}

val SPEICHES_LIMITATIONS =
    VenueLimitations(
        EventSource.SPEICHES,
        AcceptedLimitation(LimitedAspect.DESCRIPTION, "each night has one line of text, read as title and subtitle", verified = "2026-10-08"),
        AcceptedLimitation(LimitedAspect.PRICE, "entry is always free and no price is printed", verified = "2026-10-08"),
        AcceptedLimitation(LimitedAspect.TICKET_URL, "a pub with free entry sells no tickets", verified = "2026-10-08"),
        AcceptedLimitation(LimitedAspect.DOORS_TIME, "the table prints one time per night", verified = "2026-10-08"),
        AcceptedLimitation(
            LimitedAspect.ARTISTS,
            "an open stage names its host on some nights only, and the radio broadcasts name no act in a form that can be read",
            verified = "2027-01-01"
        ),
        AcceptedLimitation(LimitedAspect.PROMOTERS, "the venue presents every night itself", verified = "2026-10-13"),
        houseGenre = "Blues",
        // A night filed as `rockradio.de-live` is a talk on air, not music (event 17005).
        houseGenreTypes = setOf(EventType.CONCERT)
    )
