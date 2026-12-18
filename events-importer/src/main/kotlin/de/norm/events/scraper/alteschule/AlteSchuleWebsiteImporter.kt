package de.norm.events.scraper.alteschule

import de.norm.events.scraper.AbstractJsonApiImporter
import de.norm.events.scraper.AcceptedLimitation
import de.norm.events.scraper.ApiClient
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.LimitedAspect
import de.norm.events.scraper.VenueLimitations
import org.springframework.stereotype.Component

/**
 * Website importer for the Kulturhaus Alte Schule in Woltersdorf, a WordPress site with the Event Organiser plugin. The
 * configured URL is the `Veranstaltungen` category page. The plugin serves each category as an iCalendar feed under
 * `feed/eo-events/`, which holds every upcoming event with its full text, so the importer reads that feed only.
 *
 * @see AlteSchuleCalendarScraper for the parsing.
 * @see <a href="https://www.alte-schule-woltersdorf.de/events/category/veranstaltungen/">Kulturhaus Alte Schule Veranstaltungen</a>
 */
@Component
class AlteSchuleWebsiteImporter(
    apiClient: ApiClient
) : AbstractJsonApiImporter(apiClient, "Kulturhaus Alte Schule", { feed, _ -> AlteSchuleCalendarScraper().scrape(feed) }) {
    override val eventSource: EventSource = EventSource.KULTURHAUS_ALTE_SCHULE
    override val listsWholeProgramme: Boolean = true

    override fun requestUrl(url: String): String = url.trimEnd('/') + FEED_PATH

    private companion object {
        const val FEED_PATH = "/feed/eo-events/"
    }
}

val KULTURHAUS_ALTE_SCHULE_LIMITATIONS =
    VenueLimitations(
        EventSource.KULTURHAUS_ALTE_SCHULE,
        AcceptedLimitation(LimitedAspect.DOORS_TIME, "each event states one start time", verified = "2026-12-17"),
        AcceptedLimitation(LimitedAspect.PRICE_PRESALE, "the society names one entry price and takes reservations by e-mail", verified = "2026-12-17"),
        AcceptedLimitation(LimitedAspect.TICKET_URL, "seats are reserved by e-mail, with no ticket shop", verified = "2026-12-17"),
        AcceptedLimitation(LimitedAspect.GENRE, "the calendar names no style; a concert's style is only in its prose", verified = "2026-12-17"),
        AcceptedLimitation(LimitedAspect.SOLD_OUT, "the calendar marks no event sold out", verified = "2026-12-17"),
        AcceptedLimitation(LimitedAspect.CANCELLATION, "the calendar marks no event cancelled or moved", verified = "2026-12-17"),
        AcceptedLimitation(LimitedAspect.PROMOTERS, "the society presents every event itself, and the feed names no organiser", verified = "2026-12-18"),
        AcceptedLimitation(
            LimitedAspect.EVENT_TYPE,
            "the calendar has one category for all stage events, so the type comes from words in the title",
            verified = "2026-12-17"
        )
    )
